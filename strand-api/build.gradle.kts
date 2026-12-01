plugins {
  id("strand.library-conventions")
}

description = "strand: 전송 독립 애플리케이션 API"

dependencies {
  compileOnlyApi(libsCatalog.library("errorprone-annotations"))
  testImplementation(libsCatalog.library("archunit"))
}
