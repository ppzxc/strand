package io.github.ppzxc.gradle.policy

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

const val MAIN_SOURCE_SET = "main"
const val TEST_SOURCE_SET = "test"
const val SPOTBUGS_FILTER = "config/spotbugs/exclude.xml"
const val SPOTBUGS_TEST_FILTER = "config/spotbugs/exclude-test.xml"

data class Approval(
    val rule: String,
    val reason: String,
    val approvedBy: String,
    val reviewBy: String,
)

data class Entry(
    val path: String,
    val member: String,
    val approval: Approval,
    val spotBugs: SpotBugsAnnotation? = null,
)

data class SpotBugsEntry(val clazz: String, val member: String, val approval: Approval, val sourceSet: String)
data class PmdXPath(val path: String, val rule: String, val xpath: String)
data class PmdXPathEntry(val match: PmdXPath, val approval: Approval)

data class Registry(
    val entries: List<Entry>,
    val spotbugs: List<SpotBugsEntry>,
    val problems: List<String>,
    val pmdXpaths: List<PmdXPathEntry> = emptyList(),
)

object PolicyRegistryParser {
    private val ENTRY_ATTRIBUTES = setOf("path", "member", "rule", "approvedBy", "reviewBy", "spotbugsMatchType", "spotbugsJustification")
    private val SPOTBUGS_ATTRIBUTES = setOf("class", "member", "rule", "sourceSet", "approvedBy", "reviewBy")
    private val PMD_XPATH_ATTRIBUTES = setOf("path", "rule", "xpath", "approvedBy", "reviewBy")

    fun parse(file: File): Registry {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(file).documentElement
        val problems = mutableListOf<String>()
        if (root.tagName != "policyExceptions") {
            problems += "root element must be <policyExceptions>, was <${root.tagName}>"
        }
        unknownAttributes(root, emptySet(), problems)
        val entries = mutableListOf<Entry>()
        val spotbugs = mutableListOf<SpotBugsEntry>()
        val pmdXpaths = mutableListOf<PmdXPathEntry>()
        val children = root.childNodes
        for (index in 0 until children.length) {
            val element = children.item(index) as? Element ?: continue
            if ((0 until element.childNodes.length).any { element.childNodes.item(it) is Element }) {
                problems += "<${element.tagName}> cannot contain nested elements"
            }
            when (element.tagName) {
                "entry" -> {
                    unknownAttributes(element, ENTRY_ATTRIBUTES, problems)
                    val matchType = element.getAttribute("spotbugsMatchType")
                    val hasSpotBugs = element.hasAttribute("spotbugsMatchType") || element.hasAttribute("spotbugsJustification")
                    if (hasSpotBugs && (!element.hasAttribute("spotbugsMatchType") || !element.hasAttribute("spotbugsJustification") ||
                            matchType !in setOf("DEFAULT", "EXACT", "REGEX"))) {
                        problems += "<entry> requires a valid spotbugsMatchType and spotbugsJustification"
                    }
                    val details = if (hasSpotBugs) SpotBugsAnnotation(matchType, element.getAttribute("spotbugsJustification")) else null
                    entries += Entry(element.getAttribute("path"), element.getAttribute("member"), approval(element), details)
                }
                "spotbugs" -> {
                    unknownAttributes(element, SPOTBUGS_ATTRIBUTES, problems)
                    spotbugs += SpotBugsEntry(
                        element.getAttribute("class"),
                        element.getAttribute("member"),
                        approval(element),
                        element.getAttribute("sourceSet").ifEmpty { MAIN_SOURCE_SET },
                    )
                }
                "pmdXPath" -> {
                    unknownAttributes(element, PMD_XPATH_ATTRIBUTES, problems)
                    pmdXpaths += PmdXPathEntry(
                        PmdXPath(element.getAttribute("path"), element.getAttribute("rule"), element.getAttribute("xpath")),
                        approval(element),
                    )
                }
                else -> problems += "unknown element <${element.tagName}>"
            }
        }
        return Registry(entries, spotbugs, problems, pmdXpaths)
    }

    private fun approval(element: Element) = Approval(
        rule = element.getAttribute("rule"),
        reason = element.textContent.trim(),
        approvedBy = element.getAttribute("approvedBy"),
        reviewBy = element.getAttribute("reviewBy"),
    )

    private fun unknownAttributes(element: Element, allowed: Set<String>, problems: MutableList<String>) {
        val attributes = element.attributes
        for (index in 0 until attributes.length) {
            val name = attributes.item(index).nodeName
            if (name !in allowed) problems += "<${element.tagName}> has unknown attribute '$name'"
        }
    }
}

object PmdXPathParser {
    fun parse(files: Map<String, File>, problems: MutableList<String>): Set<PmdXPath> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val result = linkedSetOf<PmdXPath>()
        for ((path, file) in files) {
            val properties = factory.newDocumentBuilder().parse(file).getElementsByTagNameNS("*", "property")
            for (index in 0 until properties.length) {
                val property = properties.item(index) as Element
                if (property.getAttribute("name") == "violationSuppressRegex") {
                    problems += "$path: violationSuppressRegex is not supported by the policy registry"
                    continue
                }
                if (property.getAttribute("name") != "violationSuppressXPath") continue
                val rule = property.parentNode?.parentNode as? Element
                val reference = rule?.getAttribute("ref").orEmpty()
                val xpath = property.getAttribute("value")
                if (rule?.localName != "rule" || reference.isBlank() || xpath.isBlank()) {
                    problems += "$path: invalid violationSuppressXPath property"
                } else if (!result.add(PmdXPath(path, reference, xpath))) {
                    problems += "$path: duplicate violationSuppressXPath for $reference"
                }
            }
        }
        return result
    }
}

data class SpotBugsMatch(val clazz: String, val member: String, val pattern: String, val sourceSet: String)

object SpotBugsFilterParser {
    fun parse(file: File, problems: MutableList<String>, sourceSet: String): Set<SpotBugsMatch> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(file).documentElement
        if (root.tagName != "FindBugsFilter" || root.attributes.length != 0) {
            problems += "${file.name}: expected <FindBugsFilter> without attributes"
        }
        val matches = root.childNodes
        val result = linkedSetOf<SpotBugsMatch>()
        for (index in 0 until matches.length) {
            val match = matches.item(index) as? Element ?: continue
            if (match.tagName != "Match" || match.attributes.length != 0) {
                problems += "${file.name}: unsupported filter element <${match.tagName}>"
                continue
            }
            val supported = mapOf("Class" to setOf("name"), "Method" to setOf("name", "params"),
                "Field" to setOf("name"), "Bug" to setOf("pattern"))
            val children = (0 until match.childNodes.length).mapNotNull { match.childNodes.item(it) as? Element }
            val invalid = children.any { child ->
                val allowed = supported[child.tagName]
                allowed == null || (0 until child.attributes.length).any { child.attributes.item(it).nodeName !in allowed } ||
                    (0 until child.childNodes.length).any { child.childNodes.item(it) is Element }
            }
            if (invalid || children.groupingBy { it.tagName }.eachCount().any { it.value > 1 } ||
                (children.any { it.tagName == "Method" } && children.any { it.tagName == "Field" })) {
                problems += "${file.name}: unsupported or duplicate elements in <Match> #${index + 1}"
                continue
            }
            fun attribute(tag: String, name: String) =
                (match.getElementsByTagName(tag).item(0) as? Element)?.getAttribute(name).orEmpty()
            val clazz = attribute("Class", "name")
            val pattern = attribute("Bug", "pattern")
            if (clazz.isBlank() || pattern.isBlank()) {
                problems += "${file.name}: <Match> #${index + 1} needs a <Class name> and a <Bug pattern>"
                continue
            }
            val method = match.getElementsByTagName("Method").item(0) as? Element
            val member = method?.getAttribute("name").orEmpty().ifEmpty { attribute("Field", "name") }
            val signature = if (method != null && method.hasAttribute("params")) {
                "$member(${method.getAttribute("params")})"
            } else {
                member
            }
            if (!result.add(SpotBugsMatch(clazz, signature, pattern, sourceSet))) {
                problems += "${file.name}: duplicate <Match> for $clazz $signature $pattern"
            }
        }
        return result
    }
}
