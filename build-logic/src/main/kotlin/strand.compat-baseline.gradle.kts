import io.github.ppzxc.strand.buildlogic.StrandCompatExtension
import io.github.ppzxc.strand.buildlogic.compatBaselineVersion

// 호환성 기준선: "version보다 작은 X.Y.Z git 태그 중 최댓값" 하나. japicmp와 벡터 재실행 플러그인이 공유한다.
val compat = extensions.create<StrandCompatExtension>("strandCompat")
compat.baselineRepository.convention(providers.gradleProperty("strand.compat.baselineRepository").orElse("central"))
compat.gitExecutable.convention("git")
compat.vectorsPath.convention("strand-test-conformance/vectors")

tasks.register("compatBaseline") {
  group = "verification"
  description = "호환성 기준선(version보다 작은 X.Y.Z 태그 중 최댓값)을 출력한다."
  doNotTrackState("git 태그 상태를 출력만 한다")
  val baseline = compatBaselineVersion()
  inputs.property("baseline", baseline).optional(true)
  doLast {
    logger.lifecycle(
      if (baseline.isPresent) "기준선 ${baseline.get()}"
      else "비교 가능한 이전 안정 기준선이 없습니다. 공개 API 비교를 건너뜁니다.",
    )
  }
}
