object ErrorProneCollection {
  val arguments = resourceLines("collection.cfg")

  private fun resourceLines(name: String): List<String> =
    checkNotNull(javaClass.getResourceAsStream("/errorprone/$name")) { "Missing Error Prone policy: $name" }
      .bufferedReader().useLines { lines ->
        lines.map { it.substringBefore('#').trim() }.filter(String::isNotEmpty).toList()
      }
}
