package io.github.ppzxc.strand.buildlogic.policy

import java.time.LocalDate
import java.time.format.DateTimeParseException

object PolicyVerifier {
    private const val MAX_REVIEW_YEARS = 1L

    fun verify(
        registry: Registry,
        found: Set<Found>,
        today: LocalDate,
        sourceSets: Set<String>,
        spotbugsMatches: Set<SpotBugsMatch> = emptySet(),
        pmdXpaths: Set<PmdXPath> = emptySet(),
    ): List<String> {
        val problems = registry.problems.toMutableList()
        registry.entries.forEach {
            val label = "entry ${it.path} ${it.member}"
            if (it.path.isBlank()) problems += "$label: path is required"
            if (it.member.isBlank()) problems += "$label: member is required"
            problems += checkApproval(label, it.approval, today)
        }
        registry.spotbugs.forEach {
            val label = "spotbugs ${it.clazz} ${it.member}"
            problems += checkApproval(label, it.approval, today)
            if (it.sourceSet !in sourceSets) problems += "$label: unknown sourceSet '${it.sourceSet}', expected one of $sourceSets"
        }
        problems += verifySpotBugs(registry.spotbugs, spotbugsMatches)
        registry.pmdXpaths.forEach {
            val label = "pmdXPath ${it.match.path} ${it.match.rule}"
            if (it.match.path.isBlank() || it.match.rule.isBlank() || it.match.xpath.isBlank()) {
                problems += "$label: path, rule and xpath are required"
            }
            problems += checkApproval(label, it.approval, today)
        }
        val xpathKeys = registry.pmdXpaths.map { it.match }
        xpathKeys.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            problems += "duplicate pmdXPath ${it.path} ${it.rule}"
        }
        pmdXpaths.filter { it !in xpathKeys }.forEach { problems += "pmdXPath ${it.path} ${it.rule}: no entry" }
        xpathKeys.filter { it !in pmdXpaths }.toSet().forEach { problems += "orphan pmdXPath ${it.path} ${it.rule}" }
        registry.entries.groupBy { Triple(it.path, it.member, it.approval.rule) }
            .filterValues { it.size > 1 }
            .keys.forEach { problems += "duplicate entry ${it.first} ${it.second} ${it.third}" }
        val entryKeys = registry.entries.map { Triple(it.path, it.member, it.approval.rule) }.toSet()
        for ((path, _, member, rule, spotBugs) in found) {
            val label = "$path $member $rule"
            when {
                rule.equals("all", ignoreCase = true) || rule == "PMD" || rule == "PMD.*" ->
                    problems += "$label: blanket suppression is forbidden"
                spotBugs?.matchType == "REGEX" && rule in setOf(".*", "^.*$", ".+", "^.+$") ->
                    problems += "$label: blanket suppression is forbidden"
                Triple(path, member, rule) !in entryKeys ->
                    problems += "$label: suppression has no entry in the policy exception registry"
                registry.entries.first { Triple(it.path, it.member, it.approval.rule) == Triple(path, member, rule) }.spotBugs != spotBugs ->
                    problems += "$label: SpotBugs match type or justification differs from the registry"
            }
        }
        val foundKeys = found.map { Triple(it.path, it.member, it.rule) }.toSet()
        entryKeys.filter { it !in foundKeys }
            .forEach { problems += "orphan entry ${it.first} ${it.second} ${it.third}: no matching suppression" }
        return problems
    }

    private fun verifySpotBugs(entries: List<SpotBugsEntry>, matches: Set<SpotBugsMatch>): List<String> {
        val problems = mutableListOf<String>()
        val keys = entries.map { SpotBugsMatch(it.clazz, it.member, it.approval.rule, it.sourceSet) }
        fun SpotBugsMatch.label() = "${if (sourceSet == MAIN_SOURCE_SET) "" else "[$sourceSet] "}$clazz $member $pattern"
        keys.groupBy { it }.filterValues { it.size > 1 }.keys
            .forEach { problems += "duplicate spotbugs entry ${it.label()}" }
        matches.filter { it !in keys }.forEach {
            problems += "spotbugs filter ${it.label()}: no entry in the policy exception registry"
        }
        keys.filter { it !in matches }.toSet().forEach {
            problems += "orphan spotbugs entry ${it.label()}: no matching <Match> in the filter"
        }
        (keys + matches).filter { it.clazz.startsWith("~") && it.sourceSet != TEST_SOURCE_SET }.toSet().forEach {
            problems += "spotbugs ${it.label()}: wildcard class patterns are allowed only in a test source set"
        }
        return problems
    }

    private fun checkApproval(label: String, approval: Approval, today: LocalDate): List<String> {
        val problems = mutableListOf<String>()
        if (approval.rule.isBlank()) problems += "$label: rule is required"
        if (approval.reason.isBlank()) problems += "$label: reason is required"
        if (approval.approvedBy.isBlank()) problems += "$label: approvedBy is required"
        try {
            val review = LocalDate.parse(approval.reviewBy)
            if (review.isBefore(today)) problems += "$label: reviewBy ${approval.reviewBy} has expired"
            if (review.isAfter(today.plusYears(MAX_REVIEW_YEARS))) {
                problems += "$label: reviewBy ${approval.reviewBy} is more than $MAX_REVIEW_YEARS year away"
            }
        } catch (_: DateTimeParseException) {
            problems += "$label: reviewBy '${approval.reviewBy}' is not an ISO-8601 date"
        }
        return problems
    }
}
