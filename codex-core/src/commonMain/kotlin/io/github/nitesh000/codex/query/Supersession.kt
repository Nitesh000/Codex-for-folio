package io.github.nitesh000.codex.query

import io.github.nitesh000.codex.model.Fact
import io.github.nitesh000.codex.model.FactKind
import io.github.nitesh000.codex.text.Names

/** Splits visible facts into the current picture and the backstory: the newest fact wins, older ones become history. */
public object Supersession {
    public data class Split(
        val current: List<Fact>,
        val background: List<Fact>,
    )

    /** Key shared by facts that replace each other, or `null` when the fact never replaces another. */
    public fun key(f: Fact): String? =
        when {
            !f.kind.supersedes -> {
                null
            }

            f.kind == FactKind.RELATIONSHIP || f.kind == FactKind.AFFILIATION -> {
                f.entityId + ":" + f.kind.name + ":" + (f.relatedEntityId ?: Names.key(f.text))
            }

            else -> {
                f.entityId + ":" + f.kind.name
            }
        }

    public fun split(facts: List<Fact>): Split {
        val sorted = facts.sortedBy { it.position }
        val latest = HashMap<String, Fact>()
        sorted.forEach { f -> key(f)?.let { latest[it] = f } }
        val current = ArrayList<Fact>()
        val background = ArrayList<Fact>()
        val seenText = HashSet<String>()
        for (f in sorted) {
            val k = key(f)
            if (k == null) {
                // Same sentence repeated in a later chapter adds nothing.
                if (seenText.add(f.entityId + f.kind.name + Names.key(f.text))) current += f
            } else if (latest[k] === f) {
                current += f
            } else if (Names.key(f.text) != Names.key(latest.getValue(k).text)) {
                background += f
            }
        }
        return Split(current, background)
    }
}
