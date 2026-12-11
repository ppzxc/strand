package io.github.ppzxc.strand.buildlogic.policy

import com.sun.source.tree.AnnotationTree
import com.sun.source.tree.AssignmentTree
import com.sun.source.tree.ClassTree
import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.LiteralTree
import com.sun.source.tree.LambdaExpressionTree
import com.sun.source.tree.MemberSelectTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.ModifiersTree
import com.sun.source.tree.NewArrayTree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePath
import com.sun.source.util.TreePathScanner
import java.io.File
import java.nio.charset.StandardCharsets
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider

data class SpotBugsAnnotation(val matchType: String, val justification: String)
data class Found(
    val path: String,
    val sourceSet: String,
    val member: String,
    val rule: String,
    val spotBugs: SpotBugsAnnotation? = null,
)

data class ScanResult(val found: Set<Found>, val problems: List<String>)

object SuppressionScanner {
    private val TYPE_ANNOTATION = Regex("@[\\w.]+(\\([^)]*\\))?\\s*")

    fun scan(files: Map<String, File>, sourceSetOf: (String) -> String): ScanResult {
        if (files.isEmpty()) return ScanResult(emptySet(), emptyList())
        val compiler = ToolProvider.getSystemJavaCompiler() ?: error("a JDK is required to scan Java sources")
        val diagnostics = DiagnosticCollector<JavaFileObject>()
        val found = linkedSetOf<Found>()
        val problems = mutableListOf<String>()
        compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8).use { fileManager ->
            val byAbsolute = files.entries.associate { it.value.absoluteFile.toPath().normalize() to it.key }
            val units = fileManager.getJavaFileObjectsFromFiles(files.values)
            val task = compiler.getTask(null, fileManager, diagnostics, listOf("-proc:none"), null, units) as JavacTask
            for (unit in task.parse()) {
                val path = byAbsolute.getValue(File(unit.sourceFile.toUri()).toPath().normalize())
                Visitor(path, sourceSetOf(path), found, problems).scan(TreePath(unit), null)
            }
        }
        diagnostics.diagnostics
            .filter { it.kind == javax.tools.Diagnostic.Kind.ERROR }
            .forEach { problems += "${it.source?.name ?: "?"}:${it.lineNumber}: ${it.getMessage(null)}" }
        return ScanResult(found, problems)
    }

    private class Visitor(
        val path: String,
        val sourceSet: String,
        val found: MutableSet<Found>,
        val problems: MutableList<String>,
    ) : TreePathScanner<Void?, Void?>() {
        private val classNames = ArrayDeque<String>()
        private var memberName: String? = null
        private var inMemberClass = true
        private val variableCounts = mutableMapOf<String, Int>()
        private val annotatedVariables = mutableSetOf<String>()
        private val localClassCounts = mutableMapOf<String, Int>()

        private fun key() = classNames.joinToString(".") + (memberName?.let { "#$it" } ?: "")

        override fun visitCompilationUnit(node: CompilationUnitTree, p: Void?): Void? {
            node.packageAnnotations.forEach { check(it) }
            node.module?.annotations?.forEach { check(it) }
            return super.visitCompilationUnit(node, p)
        }

        override fun visitClass(node: ClassTree, p: Void?): Void? {
            val parent = currentPath.parentPath.leaf
            val memberLevel = parent is CompilationUnitTree || (parent is ClassTree && inMemberClass)
            val savedMember = memberName
            val savedInMember = inMemberClass
            if (memberLevel) {
                classNames.addLast(node.simpleName.toString())
                memberName = null
            } else {
                val enclosing = key()
                val index = (localClassCounts[enclosing] ?: 0) + 1
                localClassCounts[enclosing] = index
                val name = node.simpleName.toString().ifEmpty { "anonymous" }
                memberName = "${savedMember ?: "<initializer>"}@localclass:$name:$index"
            }
            inMemberClass = memberLevel
            check(node.modifiers)
            try {
                return super.visitClass(node, p)
            } finally {
                if (memberLevel) classNames.removeLast()
                memberName = savedMember
                inMemberClass = savedInMember
            }
        }

        override fun visitMethod(node: MethodTree, p: Void?): Void? {
            val saved = memberName
            memberName = if (inMemberClass || saved == null) signature(node) else "$saved@${signature(node)}"
            check(node.modifiers)
            try {
                return super.visitMethod(node, p)
            } finally {
                memberName = saved
            }
        }

        override fun visitVariable(node: VariableTree, p: Void?): Void? {
            val field = inMemberClass && currentPath.parentPath.leaf is ClassTree
            val saved = memberName
            if (field) {
                memberName = node.name.toString()
            } else {
                val parent = currentPath.parentPath.leaf
                val kind = if (parent is MethodTree || parent is LambdaExpressionTree) "parameter" else "local"
                memberName = "${saved ?: "<initializer>"}@$kind:${node.name}"
                val variableKey = key()
                val annotated = node.modifiers.annotations.any {
                    it.annotationType.toString().substringAfterLast('.') in setOf("SuppressWarnings", "SuppressFBWarnings")
                }
                val count = (variableCounts[variableKey] ?: 0) + 1
                variableCounts[variableKey] = count
                if (annotated) annotatedVariables.add(variableKey)
                if (count > 1 && variableKey in annotatedVariables) {
                    problems += "$path $variableKey: ambiguous annotated variable; use unique names within the member"
                }
            }
            check(node.modifiers)
            if (!field) memberName = saved
            try {
                return super.visitVariable(node, p)
            } finally {
                memberName = saved
            }
        }

        private fun signature(node: MethodTree): String =
            node.name.toString() + node.parameters.joinToString(",", "(", ")") {
                TYPE_ANNOTATION.replace(it.type.toString(), "").replace(" ", "")
            }

        private fun check(modifiers: ModifiersTree) = modifiers.annotations.forEach { check(it) }

        private fun check(annotation: AnnotationTree) {
            val simple = when (val type = annotation.annotationType) {
                is IdentifierTree -> type.name.toString()
                is MemberSelectTree -> type.identifier.toString()
                else -> return
            }
            if (simple != "SuppressWarnings" && simple != "SuppressFBWarnings") return
            val attributes = annotation.arguments.filterIsInstance<AssignmentTree>().associateBy { it.variable.toString() }
            val spotBugs = if (simple == "SuppressFBWarnings") {
                val matchType = attributes["matchType"]?.expression?.toString()?.substringAfterLast('.') ?: "DEFAULT"
                val justificationValue = attributes["justification"]?.expression
                val justification = if (justificationValue == null) "" else (justificationValue as? LiteralTree)?.value as? String
                if (matchType !in setOf("DEFAULT", "EXACT", "REGEX") || justification == null) {
                    problems += "$path ${key()}: @$simple has an unsupported matchType or justification"
                    return
                }
                SpotBugsAnnotation(matchType, justification)
            } else {
                null
            }
            val argument = annotation.arguments.firstOrNull {
                it !is AssignmentTree || it.variable.toString() == "value"
            }
            if (argument == null) {
                problems += "$path ${key()}: @$simple requires explicit rule values"
                return
            }
            val value = (argument as? AssignmentTree)?.expression ?: argument
            val values = when (value) {
                is NewArrayTree -> value.initializers.orEmpty()
                else -> listOf(value)
            }
            if (values.isEmpty()) {
                problems += "$path ${key()}: @$simple requires explicit rule values"
            }
            for (item in values) {
                val literal = (item as? LiteralTree)?.value as? String
                if (literal == null) {
                    problems += "$path ${key()}: @$simple value must be a string literal"
                } else {
                    val suppression = Found(path, sourceSet, key(), literal, spotBugs)
                    if (found.any { it.path == path && it.member == key() && it.rule == literal }) {
                        problems += "$path ${key()}: duplicate suppression $literal"
                    } else {
                        found += suppression
                    }
                }
            }
        }
    }
}
