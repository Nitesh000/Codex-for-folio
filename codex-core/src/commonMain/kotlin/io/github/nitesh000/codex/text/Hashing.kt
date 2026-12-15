package io.github.nitesh000.codex.text

/** Small, dependency-free, stable hashing (FNV-1a 64-bit) used for cache keys. */
public object Hashing {
    private const val OFFSET: ULong = 0xcbf29ce484222325uL
    private const val PRIME: ULong = 0x100000001b3uL

    public fun fnv1a64(parts: Iterable<String>): String {
        var hash = OFFSET
        for (part in parts) {
            for (c in part) {
                val code = c.code
                hash = (hash xor (code and 0xFF).toULong()) * PRIME
                hash = (hash xor (code ushr 8).toULong()) * PRIME
            }
            hash = (hash xor 0x1FuL) * PRIME // part separator
        }
        return hash.toString(16).padStart(16, '0')
    }

    public fun fnv1a64(vararg parts: String): String = fnv1a64(parts.asIterable())
}
