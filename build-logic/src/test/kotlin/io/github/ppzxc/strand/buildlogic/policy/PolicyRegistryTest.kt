package io.github.ppzxc.strand.buildlogic.policy

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolicyExceptionsTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val sources = setOf("main", "test")

    private fun scan(source: String, path: String = "src/main/java/p/A.java"): ScanResult {
        val dir = Files.createTempDirectory("policy").toFile()
        val file = File(dir, "A.java").apply { writeText(source) }
        return SuppressionScanner.scan(mapOf(path to file)) { "main" }
    }

    private fun approval(rule: String, review: String = "2027-06-01", by: String = "owner", reason: String = "why") =
        Approval(rule, reason, by, review)

    @Test
    fun scannerKeysMembersByEnclosingDeclaration() {
        val result = scan(
            """
            package p;
            @SuppressWarnings("ArrayRecordComponent")
            class A {
                @SuppressWarnings({"PMD.CloseResource", "unchecked"}) void m() {}
                @SuppressWarnings("PMD.CloseResource") void m(int x) {}
                @SuppressWarnings("PMD.UnusedAssignment") A() {}
                @SuppressWarnings("PMD.SystemPrintln") static final int F = 1;
                void local() { @SuppressWarnings("PMD.CloseResource") var v = 1; }
                void anon() { new Object() { @SuppressWarnings("PMD.X") void inner() {} }; }
                static class B { @SuppressWarnings("PMD.Y") void n() {} }
                record R(@SuppressWarnings("PMD.Z") int a) {}
            }
            """.trimIndent(),
        )
        val keys = result.found.map { it.member to it.rule }.toSet()
        assertEquals(
            setOf(
                "A" to "ArrayRecordComponent",
                "A#m()" to "PMD.CloseResource",
                "A#m()" to "unchecked",
                "A#m(int)" to "PMD.CloseResource",
                "A#<init>()" to "PMD.UnusedAssignment",
                "A#F" to "PMD.SystemPrintln",
                "A#local()@local:v" to "PMD.CloseResource",
                "A#anon()@localclass:anonymous:1@inner()" to "PMD.X",
                "A.B#n()" to "PMD.Y",
                "A.R#a" to "PMD.Z",
            ),
            keys,
        )
        assertEquals(emptyList(), result.problems)
        assertTrue(result.found.all { it.sourceSet == "main" })
    }

    @Test
    fun movingAnApprovedLocalSuppressionToItsMethodChangesTheKey() {
        val local = scan("class A { void m() { @SuppressWarnings(\"PMD.X\") int v = 1; } }")
        val method = scan("class A { @SuppressWarnings(\"PMD.X\") void m() { int v = 1; } }")
        assertEquals(setOf("A#m()@local:v"), local.found.map { it.member }.toSet())
        assertEquals(setOf("A#m()"), method.found.map { it.member }.toSet())
        val registry = Registry(
            listOf(Entry("src/main/java/p/A.java", "A#m()@local:v", approval("PMD.X"))),
            emptyList(),
            emptyList(),
        )
        assertEquals(emptyList(), PolicyVerifier.verify(registry, local.found, today, sources))
        val problems = PolicyVerifier.verify(registry, method.found, today, sources)
        assertTrue(problems.any { it.contains("suppression has no entry") }, problems.toString())
        assertTrue(problems.any { it.contains("orphan entry") }, problems.toString())
    }

    @Test
    fun ambiguousAnnotatedLocalNamesFailClosed() {
        val result = scan("class A { void m() { { @SuppressWarnings(\"PMD.X\") int v = 1; } { @SuppressWarnings(\"PMD.Y\") int v = 2; } } }")
        assertTrue(result.problems.any { it.contains("ambiguous annotated variable") }, result.problems.toString())
    }

    @Test
    fun anUnannotatedSameNamedLocalAlsoMakesTheApprovalAmbiguous() {
        for (source in listOf(
            "class A { void m() { { @SuppressWarnings(\"PMD.X\") int v = 1; } { int v = 2; } } }",
            "class A { void m() { { int v = 1; } { @SuppressWarnings(\"PMD.X\") int v = 2; } } }",
        )) {
            assertTrue(scan(source).problems.any { it.contains("ambiguous annotated variable") })
        }
    }

    @Test
    fun javaLocalClassesHaveDistinctKeysFromMethodsAndEachOther() {
        val result = scan("class A { void m() { @SuppressWarnings(\"PMD.X\") class Local {} @SuppressWarnings(\"PMD.Y\") class Other {} } }")
        assertEquals(setOf("A#m()@localclass:Local:1", "A#m()@localclass:Other:2"), result.found.map { it.member }.toSet())
    }

    @Test
    fun scannerKeysOverloadsBySimpleParameterTypes() {
        val result = scan(
            """
            class A {
                @SuppressWarnings("PMD.X") void g(@Deprecated java.util.List<String> a, int... b) {}
            }
            """.trimIndent(),
        )
        assertEquals(setOf("A#g(java.util.List<String>,int[])"), result.found.map { it.member }.toSet())
    }

    @Test
    fun scannerSeesModuleAnnotations() {
        val result = scan("@SuppressWarnings(\"PMD.CloseResource\") module m {}", "src/main/java/module-info.java")
        assertEquals(setOf("PMD.CloseResource"), result.found.map { it.rule }.toSet())
    }

    @Test
    fun scannerRejectsNonLiteralValuesAndSyntaxErrors() {
        assertEquals(1, scan("class A { static final String K = \"x\"; @SuppressWarnings(K) void m() {} }").problems.size)
        assertTrue(scan("class A {").problems.isNotEmpty())
    }

    @Test
    fun scannerReadsSpotBugsPatternsAlongsideJustification() {
        val result = scan("""
            class A {
                @SuppressFBWarnings(value = {"EI_EXPOSE_REP", "EI_EXPOSE_REP2"}, justification = "fixture")
                Object value;
            }
        """.trimIndent())
        assertEquals(setOf("A#value" to "EI_EXPOSE_REP", "A#value" to "EI_EXPOSE_REP2"),
            result.found.map { it.member to it.rule }.toSet())
        assertTrue(result.found.all { it.spotBugs == SpotBugsAnnotation("DEFAULT", "fixture") })
        assertEquals(emptyList(), result.problems)
        assertTrue(scan("class A { @SuppressFBWarnings(justification = \"all\") Object f; }").problems.isNotEmpty())
    }

    @Test
    fun verifierRejectsSpotBugsAnnotationMetadataDrift() {
        val details = SpotBugsAnnotation("DEFAULT", "fixture")
        val entry = Entry("a", "A#field", approval("EI_EXPOSE_REP"), details)
        val registry = Registry(listOf(entry), emptyList(), emptyList())
        val found = Found("a", "test", "A#field", "EI_EXPOSE_REP", details)
        assertEquals(emptyList(), PolicyVerifier.verify(registry, setOf(found), today, sources))
        assertTrue(PolicyVerifier.verify(registry, setOf(found.copy(spotBugs = details.copy(matchType = "REGEX"))), today, sources)
            .any { it.contains("match type or justification differs") })
        assertTrue(PolicyVerifier.verify(registry, setOf(found.copy(spotBugs = details.copy(justification = "changed"))), today, sources)
            .any { it.contains("match type or justification differs") })
    }

    @Test
    fun verifierRejectsBlanketSpotBugsRegexEvenWhenRegistered() {
        val details = SpotBugsAnnotation("REGEX", "fixture")
        val registry = Registry(listOf(Entry("a", "A", approval(".*"), details)), emptyList(), emptyList())
        val found = setOf(Found("a", "test", "A", ".*", details))
        assertTrue(PolicyVerifier.verify(registry, found, today, sources).any { it.contains("blanket suppression") })
    }

    @Test
    fun kotlinScannerDistinguishesExpressionAndDeclarationSuppressions() {
        val path = "build-logic/src/main/kotlin/A.kt"
        val file = File.createTempFile("policy", ".kt").apply {
            writeText(
                """
                import kotlin.Suppress as Ignore

                @Suppress("unused")
                class A {
                    @Ignore("unused")
                    fun f(value: Boolean) {
                        val result = run {
                            @kotlin.Suppress("UsePropertyAccessSyntax")
                            setEnabled(value)
                        }
                    }
                }
                """.trimIndent(),
            )
        }
        val scan = KotlinSuppressionScanner.scan(mapOf(path to file))
        assertEquals(emptyList(), scan.problems)
        assertEquals(
            setOf("A" to "unused", "A#f(Boolean)" to "unused", "A#f(Boolean)@setEnabled(value)@occurrence:1" to "UsePropertyAccessSyntax"),
            scan.found.map { it.member to it.rule }.toSet(),
        )
    }

    @Test
    fun kotlinLocalAndParameterSuppressionsDoNotShareTheFunctionKey() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("class A { fun f(@Suppress(\"unused\") p: Int) { @Suppress(\"unused\") val v = p } }")
        }
        val scan = KotlinSuppressionScanner.scan(mapOf("A.kt" to file))
        assertEquals(emptyList(), scan.problems)
        assertEquals(setOf("A#f(Int)@parameter:p", "A#f(Int)@local:v"), scan.found.map { it.member }.toSet())
    }

    @Test
    fun kotlinRejectsDuplicateValuesAndAmbiguousLocalNames() {
        val file = File.createTempFile("policy", ".kt")
        file.writeText("class A { fun f() { if (true) { @Suppress(\"unused\") val v = 1 }; if (true) { val v = 2 } } }")
        assertTrue(KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).problems.any { it.contains("ambiguous annotated variable") })
        file.writeText("@Suppress(\"unused\", \"unused\") class A")
        assertTrue(KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).problems.any { it.contains("duplicate Kotlin suppression") })
    }

    @Test
    fun kotlinUseSiteTargetsAndDestructuringCannotDrift() {
        val file = File.createTempFile("policy", ".kt")
        fun scanKotlin(source: String): ScanResult {
            file.writeText(source)
            return KotlinSuppressionScanner.scan(mapOf("A.kt" to file))
        }
        val getter = scanKotlin("class A { @get:Suppress(\"unused\") val value = 1 }")
        val field = scanKotlin("class A { @field:Suppress(\"unused\") val value = 1 }")
        val fileTarget = scanKotlin("@file:Suppress(\"unused\")\nclass A")
        assertTrue(getter.found != field.found)
        assertTrue(getter.found.single().member.contains("target:get"))
        assertTrue(field.found.single().member.contains("target:field"))
        assertTrue(fileTarget.found.single().member.contains("target:file"))
        val destructured = scanKotlin("fun f() { @Suppress(\"unused\") val (a, b) = Pair(1, 2) }")
        assertTrue(destructured.problems.any { it.contains("destructuring suppressions") })
    }

    @Test
    fun kotlinRejectsSuppressionsInLocalClasses() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("class A { fun f() { @Suppress(\"unused\") class Local } }")
        }
        assertTrue(KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).problems.any { it.contains("local or anonymous classes") })
    }

    @Test
    fun kotlinIdenticalExpressionsHaveDifferentSuppressionKeys() {
        val file = File.createTempFile("policy", ".kt")
        fun key(source: String): String {
            file.writeText(source)
            return KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).found.single().member
        }
        val first = key("fun f() { @Suppress(\"unused\") run { }; run { } }")
        val second = key("fun f() { run { }; @Suppress(\"unused\") run { } }")
        assertTrue(first != second)
    }

    @Test
    fun kotlinReceiverAndAccessorTargetsHaveDistinctKeys() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("""
                class A {
                    @Suppress("unused") fun String.f() {}
                    @Suppress("unused") fun Int.f() {}
                    var value: Int = 0
                        @Suppress("unused") get() = field
                        @Suppress("unused") set(value) { field = value }
                }
            """.trimIndent())
        }
        val result = KotlinSuppressionScanner.scan(mapOf("A.kt" to file))
        assertEquals(emptyList(), result.problems)
        assertEquals(setOf("A#String.f()", "A#Int.f()", "A#value@accessor:get", "A#value@accessor:set"), result.found.map { it.member }.toSet())
    }

    @Test
    fun kotlinExtensionPropertiesAndLocalFunctionsAreScopedSafely() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("""
                @Suppress("unused") val String.foo: Int get() = 1
                @Suppress("unused") val Int.foo: Int get() = 2
            """.trimIndent())
        }
        val properties = KotlinSuppressionScanner.scan(mapOf("A.kt" to file))
        assertEquals(setOf("String.foo", "Int.foo"), properties.found.map { it.member }.toSet())
        file.writeText("fun a() { @Suppress(\"unused\") fun local() {} }")
        assertTrue(KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).problems.any { it.contains("local functions") })
    }

    @Test
    fun kotlinTypeParameterSuppressionsFailClosed() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("class A { fun <@Suppress(\"unused\") T> first() {} ; fun <T> second() {} }")
        }
        assertTrue(KotlinSuppressionScanner.scan(mapOf("A.kt" to file)).problems.any { it.contains("type-parameter suppressions") })
    }

    @Test
    fun unsupportedKotlinConstructorSuppressionsFailClosed() {
        val file = File.createTempFile("policy", ".kt").apply {
            writeText("class A @Suppress(\"unused\") constructor()")
        }
        val scan = KotlinSuppressionScanner.scan(mapOf("A.kt" to file))
        assertTrue(scan.problems.any { it.contains("unsupported Kotlin suppression target") }, scan.problems.toString())
    }

    @Test
    fun verifierAcceptsMatchingRegistry() {
        val registry = Registry(
            listOf(Entry("src/main/java/A.java", "A#m", approval("PMD.X"))),
            emptyList(),
            emptyList(),
        )
        val found = setOf(Found("src/main/java/A.java", "main", "A#m", "PMD.X"))
        assertEquals(emptyList(), PolicyVerifier.verify(registry, found, today, sources))
    }

    @Test
    fun verifierReportsMissingOrphanRedundantAndBlanket() {
        val registry = Registry(
            listOf(Entry("src/main/java/A.java", "A#gone", approval("PMD.X"))),
            emptyList(),
            emptyList(),
        )
        val found = setOf(
            Found("src/main/java/A.java", "main", "A#m", "PMD.Y"),
            Found("src/test/java/T.java", "test", "T#t", "PMD.CloseResource"),
            Found("src/main/java/A.java", "main", "A#b", "PMD"),
        )
        val text = PolicyVerifier.verify(registry, found, today, sources).joinToString("\n")
        assertTrue("A#m PMD.Y: suppression has no entry" in text, text)
        assertTrue("orphan entry src/main/java/A.java A#gone PMD.X" in text, text)
        assertTrue("T#t PMD.CloseResource: suppression has no entry" in text, text)
        assertTrue("blanket suppression" in text, text)
    }

    @Test
    fun verifierRejectsExpiredFarAndMalformedApprovals() {
        fun problems(review: String, by: String = "owner", reason: String = "why") = PolicyVerifier.verify(
            Registry(listOf(Entry("a", "A", approval("PMD.X", review, by, reason))), emptyList(), emptyList()),
            setOf(Found("a", "main", "A", "PMD.X")),
            today,
            sources,
        ).joinToString("\n")
        assertTrue("expired" in problems("2026-11-30"))
        assertTrue("more than 1 year" in problems("2027-12-02"))
        assertTrue("not an ISO-8601 date" in problems("soon"))
        assertTrue("approvedBy is required" in problems("2027-06-01", by = ""))
        assertTrue("reason is required" in problems("2027-06-01", reason = ""))
        assertEquals("", problems("2027-12-01"))
    }

    @Test
    fun verifierRejectsDuplicates() {
        val entry = Entry("a", "A", approval("PMD.X"))
        val registry = Registry(
            listOf(entry, entry),
            emptyList(),
            emptyList(),
        )
        val text = PolicyVerifier.verify(registry, setOf(Found("a", "main", "A", "PMD.X")), today, sources).joinToString("\n")
        assertTrue("duplicate entry a A PMD.X" in text, text)
    }

    @Test
    fun verifierMatchesSpotBugsFilterAgainstRegistry() {
        val kept = SpotBugsMatch("p.C", "m", "EI", "main")
        val registry = Registry(
            emptyList(),
            listOf(
                SpotBugsEntry("p.C", "m", approval("EI"), "main"),
                SpotBugsEntry("p.Gone", "", approval("SE", review = "2020-01-01"), "main"),
            ),
            emptyList(),
        )
        val text = PolicyVerifier.verify(registry, emptySet(), today, sources, setOf(kept, SpotBugsMatch("p.New", "", "XX", "main")))
            .joinToString("\n")
        assertTrue("spotbugs filter p.New  XX: no entry" in text, text)
        assertTrue("orphan spotbugs entry p.Gone  SE" in text, text)
        assertTrue("spotbugs p.Gone : reviewBy 2020-01-01 has expired" in text, text)
        assertTrue("p.C m" !in text.replace("spotbugs p.C m", ""), text)
    }

    @Test
    fun verifierAllowsSpotBugsWildcardsOnlyInTestSourceSet() {
        val wildcardTest = SpotBugsMatch("~.*", "", "XX", "test")
        val wildcardMain = SpotBugsMatch("~.*", "", "YY", "main")
        val registry = Registry(
            emptyList(),
            listOf(
                SpotBugsEntry("~.*", "", approval("XX"), "test"),
                SpotBugsEntry("~.*", "", approval("YY"), "main"),
                SpotBugsEntry("p.C", "", approval("ZZ"), "bench"),
            ),
            emptyList(),
        )
        val text = PolicyVerifier.verify(registry, emptySet(), today, sources, setOf(wildcardTest, wildcardMain)).joinToString("\n")
        assertTrue("spotbugs ~.*  YY: wildcard class patterns are allowed only in a test source set" in text, text)
        assertTrue("[test] ~.*  XX" !in text, text)
        assertTrue("unknown sourceSet 'bench'" in text, text)
    }

    @Test
    fun parserReadsEntriesAndFlagsUnknownContent() {
        val file = File.createTempFile("policy", ".xml").apply {
            writeText(
                """
                <policyExceptions>
                  <scoped sourceSet="test" rule="PMD.CloseResource" approvedBy="o" reviewBy="2027-01-01"> reason </scoped>
                  <entry path="p" member="M" rule="PMD.X" approvedBy="o" reviewBy="2027-01-01" extra="1">r</entry>
                  <bogus/>
                </policyExceptions>
                """.trimIndent(),
            )
        }
        val registry = PolicyRegistryParser.parse(file)
        assertEquals("M", registry.entries.single().member)
        assertEquals(3, registry.problems.size)
    }

    @Test
    fun parsersReadSpotBugsSourceSetAndTagFilterMatches() {
        val registryFile = File.createTempFile("policy", ".xml").apply {
            writeText(
                """
                <policyExceptions>
                  <spotbugs class="~.*" member="" sourceSet="test" rule="A" approvedBy="o" reviewBy="2027-01-01">r</spotbugs>
                  <spotbugs class="p.C" member="m" rule="B" approvedBy="o" reviewBy="2027-01-01">r</spotbugs>
                </policyExceptions>
                """.trimIndent(),
            )
        }
        val spotbugs = PolicyRegistryParser.parse(registryFile).spotbugs
        assertEquals(listOf("test", "main"), spotbugs.map { it.sourceSet })

        val filterFile = File.createTempFile("filter", ".xml").apply {
            writeText("<FindBugsFilter><Match><Class name=\"p.C\"/><Bug pattern=\"B\"/></Match></FindBugsFilter>")
        }
        val problems = mutableListOf<String>()
        val matches = SpotBugsFilterParser.parse(filterFile, problems, TEST_SOURCE_SET)
        assertEquals(setOf(SpotBugsMatch("p.C", "", "B", TEST_SOURCE_SET)), matches)
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun spotBugsFilterDistinguishesZeroArgumentMethodsFromAllOverloads() {
        val file = File.createTempFile("filter", ".xml").apply {
            writeText("""
                <FindBugsFilter>
                  <Match><Class name="p.C"/><Method name="m" params=""/><Bug pattern="A"/></Match>
                  <Match><Class name="p.C"/><Method name="m"/><Bug pattern="B"/></Match>
                </FindBugsFilter>
            """.trimIndent())
        }
        val problems = mutableListOf<String>()
        val matches = SpotBugsFilterParser.parse(file, problems, MAIN_SOURCE_SET)
        assertEquals(setOf(SpotBugsMatch("p.C", "m()", "A", "main"), SpotBugsMatch("p.C", "m", "B", "main")), matches)
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun spotBugsFilterRejectsConditionsItCannotCompare() {
        val file = File.createTempFile("filter", ".xml").apply {
            writeText("""
                <FindBugsFilter>
                  <Match><Class name="p.C"/><Bug pattern="A"/><Not><Method name="m"/></Not></Match>
                </FindBugsFilter>
            """.trimIndent())
        }
        val problems = mutableListOf<String>()
        assertTrue(SpotBugsFilterParser.parse(file, problems, MAIN_SOURCE_SET).isEmpty())
        assertTrue(problems.any { it.contains("unsupported") })
    }

    @Test
    fun pmdXPathMustMatchTheRegisteredRuleAndExpression() {
        val file = File.createTempFile("pmd", ".xml").apply {
            writeText("""
                <ruleset><rule ref="category/java/design.xml/LawOfDemeter"><properties>
                  <property name="violationSuppressXPath" value="//ClassDeclaration"/>
                </properties></rule></ruleset>
            """.trimIndent())
        }
        val problems = mutableListOf<String>()
        val matches = PmdXPathParser.parse(mapOf("config/pmd/rules.xml" to file), problems)
        val match = PmdXPath("config/pmd/rules.xml", "category/java/design.xml/LawOfDemeter", "//ClassDeclaration")
        assertEquals(setOf(match), matches)
        val registry = Registry(emptyList(), emptyList(), emptyList(), listOf(PmdXPathEntry(match, approval(match.rule))))
        assertEquals(emptyList(), PolicyVerifier.verify(registry, emptySet(), today, sources, pmdXpaths = matches))
        val changed = setOf(match.copy(xpath = "//MethodDeclaration"))
        val diagnostics = PolicyVerifier.verify(registry, emptySet(), today, sources, pmdXpaths = changed)
        assertTrue(diagnostics.any { it.contains("no entry") })
        assertTrue(diagnostics.any { it.contains("orphan pmdXPath") })
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun pmdSuppressionsCannotHideBehindXmlPrefixesOrUntrackedRegexes() {
        val file = File.createTempFile("pmd", ".xml").apply {
            writeText("""
                <p:ruleset xmlns:p="http://pmd.sourceforge.net/ruleset/2.0.0">
                  <p:rule ref="category/java/design.xml/LawOfDemeter"><p:properties>
                    <p:property name="violationSuppressXPath" value="//ClassDeclaration"/>
                    <p:property name="violationSuppressRegex" value=".*"/>
                  </p:properties></p:rule>
                </p:ruleset>
            """.trimIndent())
        }
        val problems = mutableListOf<String>()
        val matches = PmdXPathParser.parse(mapOf("rules.xml" to file), problems)
        assertEquals(setOf(PmdXPath("rules.xml", "category/java/design.xml/LawOfDemeter", "//ClassDeclaration")), matches)
        assertTrue(problems.any { it.contains("violationSuppressRegex") })
    }
}
