package to.spora.android

/**
 * A name or value put into a sentence, isolated from it (Unicode FSI…PDI):
 * in an Arabic sentence a Latin name, or the reverse, keeps its own direction
 * and does not carry the punctuation around it to the other side. Invisible,
 * and without effect where both run the same way.
 */
fun String.isolated(): String = "\u2068$this\u2069"
