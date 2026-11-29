// Groups plain tokens by their path, so emitters can nest them: space.xs → Space { xs }, layout.pane.list →
// Layout { Pane { list } }. Order follows tokens.json.
package app.yeahbuddy.tools.tokens

internal object TokenTree {
    class Group(val path: List<String>, val tokens: List<Token>, val children: List<Group>)

    fun of(tokens: List<Token>): Group = group(emptyList(), tokens)

    private fun group(path: List<String>, tokens: List<Token>): Group {
        val depth = path.size
        val (here, deeper) = tokens.partition { it.path.size == depth + 1 }
        val children = deeper.groupBy { it.path[depth] }.map { (name, inside) -> group(path + name, inside) }
        return Group(path, here, children)
    }
}
