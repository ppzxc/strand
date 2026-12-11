package io.github.ppzxc.strand.buildlogic.policy

import java.io.File
import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.cli.extensionsStorage
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtTypeParameter

object KotlinSuppressionScanner {
    @OptIn(CoreEnvironmentDeprecation::class, CompilerConfiguration.Internals::class, ExperimentalCompilerApi::class)
    fun scan(files: Map<String, File>): ScanResult {
        val found = mutableSetOf<Found>()
        val problems = mutableListOf<String>()
        val disposable = Disposer.newDisposable()
        try {
            val configuration = CompilerConfiguration().apply {
                extensionsStorage = CompilerPluginRegistrar.ExtensionStorage()
            }
            val environment = KotlinCoreEnvironment.createForProduction(disposable, configuration, EnvironmentConfigFiles.JVM_CONFIG_FILES)
            val factory = KtPsiFactory(environment.project)
            for ((path, file) in files) {
                val source = factory.createFile(file.name, file.readText())
                PsiTreeUtil.findChildrenOfType(source, PsiErrorElement::class.java).forEach {
                    problems += "$path: Kotlin syntax error: ${it.errorDescription}"
                }
                val aliases = source.importDirectives.filter { it.importedFqName?.asString() == "kotlin.Suppress" }
                    .mapNotNull { it.aliasName }.toSet()
                val variables = PsiTreeUtil.findChildrenOfType(source, KtProperty::class.java).filter { it.isLocal } +
                    PsiTreeUtil.findChildrenOfType(source, KtParameter::class.java)
                val variableCounts = variables.groupingBy { variableKey(it) }.eachCount()
                for (annotation in PsiTreeUtil.findChildrenOfType(source, KtAnnotationEntry::class.java)) {
                    val type = annotation.typeReference?.text
                    if (type != "Suppress" && type != "kotlin.Suppress" && type !in aliases) continue
                    val member = memberKey(annotation)
                    val target = annotation.parent?.parent
                    if (target !is KtClassOrObject && target !is KtNamedFunction && target !is KtProperty &&
                        target !is KtPropertyAccessor && target !is KtParameter && target !is KtFile &&
                        target !is KtAnnotatedExpression && annotation.parent !is KtAnnotatedExpression &&
                        target !is KtTypeParameter && target !is KtDestructuringDeclaration) {
                        problems += "$path $member: unsupported Kotlin suppression target ${target?.javaClass?.simpleName}"
                    }
                    if (generateSequence(annotation.parent) { it.parent }
                            .filterIsInstance<KtClassOrObject>().any { it.isLocal || it.name == null }) {
                        problems += "$path $member: Kotlin suppressions inside local or anonymous classes are not supported"
                    }
                    if (generateSequence(annotation.parent) { it.parent }
                            .filterIsInstance<KtNamedFunction>().any { it.isLocal }) {
                        problems += "$path $member: Kotlin suppressions inside local functions are not supported"
                    }
                    if (annotation.parent?.parent is KtTypeParameter) {
                        problems += "$path $member: Kotlin type-parameter suppressions are not supported"
                    }
                    if (annotation.parent?.parent is KtDestructuringDeclaration) {
                        problems += "$path $member: Kotlin destructuring suppressions are not supported; annotate individual declarations"
                    }
                    if (variableTarget(annotation) != null && (variableCounts[member] ?: 0) > 1) {
                        problems += "$path $member: ambiguous annotated variable; use unique names within the member"
                    }
                    if (annotation.valueArguments.isEmpty()) {
                        problems += "$path $member: Kotlin @Suppress requires explicit rule values"
                    }
                    for (argument in annotation.valueArguments) {
                        val value = argument.getArgumentExpression() as? KtStringTemplateExpression
                        if (value == null || value.entries.any { it !is KtLiteralStringTemplateEntry }) {
                            problems += "$path $member: Kotlin @Suppress value must be a string literal"
                        } else {
                            val item = Found(path, "build-logic", member, value.entries.joinToString("") { it.text })
                            if (!found.add(item)) problems += "$path $member: duplicate Kotlin suppression ${item.rule}"
                        }
                    }
                }
            }
        } finally {
            Disposer.dispose(disposable)
        }
        return ScanResult(found, problems)
    }

    private fun variableTarget(annotation: KtAnnotationEntry): KtNamedDeclaration? {
        val target = annotation.parent?.parent
        return when (target) {
            is KtProperty -> target.takeIf { it.isLocal }
            is KtParameter -> target
            else -> null
        }
    }

    private fun functionKey(function: KtNamedFunction): String {
        val receiver = function.receiverTypeReference?.text?.let { "$it." }.orEmpty()
        return receiver + function.name + function.valueParameters.joinToString(",", "(", ")") {
            it.typeReference?.text.orEmpty()
        }
    }

    private fun variableKey(target: KtNamedDeclaration): String {
        val parents = generateSequence(target.parent) { it.parent }.toList()
        val classes = parents.filterIsInstance<KtClassOrObject>().asReversed().mapNotNull { it.name }.joinToString(".")
        val function = parents.filterIsInstance<KtNamedFunction>().firstOrNull()
        val name = function?.let(::functionKey).orEmpty()
        val member = listOf(classes, name).filter { it.isNotEmpty() }.joinToString("#").ifEmpty { "<file>" }
        val kind = if (target is KtParameter) "parameter" else "local"
        return "$member@$kind:${target.name.orEmpty()}"
    }

    private fun memberKey(annotation: KtAnnotationEntry): String {
        val parents = generateSequence(annotation.parent) { it.parent }.toList()
        val classes = parents.filterIsInstance<KtClassOrObject>().asReversed().mapNotNull { it.name }.joinToString(".")
        val variable = variableTarget(annotation)
        val declaration = if (variable != null) {
            parents.filterIsInstance<KtNamedFunction>().firstOrNull()
        } else {
            parents.filterIsInstance<KtNamedDeclaration>()
                .firstOrNull { it.nameIdentifier != null && (it !is KtProperty || !it.isLocal) }
        }
        val name = when (declaration) {
            is KtClassOrObject, null -> ""
            is KtNamedFunction -> functionKey(declaration)
            is KtProperty -> declaration.receiverTypeReference?.text?.let { "$it." }.orEmpty() + declaration.name.orEmpty()
            else -> declaration.name.orEmpty()
        }
        val expression = parents.takeWhile { it != declaration }.filterIsInstance<KtAnnotatedExpression>()
            .firstOrNull()?.baseExpression
        val member = listOf(classes, name).filter { it.isNotEmpty() }.joinToString("#").ifEmpty { "<file>" }
        val targetMember = if (variable == null) member else variableKey(variable)
        val expressionMember = if (expression == null) targetMember else {
            val scope = declaration ?: annotation.containingKtFile
            val matches = PsiTreeUtil.findChildrenOfType(scope, KtExpression::class.java)
                .filter { it !is KtAnnotatedExpression && it.text == expression.text }
                .sortedBy { it.textOffset }
            val index = matches.indexOf(expression)
            check(index >= 0) { "annotated expression is outside its declaration" }
            "$targetMember@${expression.text}@occurrence:${index + 1}"
        }
        val accessor = annotation.parent?.parent as? KtPropertyAccessor
        val accessorMember = if (accessor == null) expressionMember else {
            "$expressionMember@accessor:${if (accessor.isGetter) "get" else "set"}"
        }
        return annotation.useSiteTarget?.text?.let { "$accessorMember@target:$it" } ?: accessorMember
    }
}
