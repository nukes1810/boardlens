package com.boardlens.viewer.core

/**
 * Growable primitive arrays. A real GenCAD board has ~170k copper segments and
 * ~27k pins; boxing those into `ArrayList<Int>` would allocate two objects per
 * entry and make the parse dominated by GC, so the parser collects them in
 * these instead.
 */
class IntList(initialCapacity: Int = 16) {
    private var data = IntArray(initialCapacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun addAll(a: Int, b: Int, c: Int, d: Int) {
        add(a); add(b); add(c); add(d)
    }

    operator fun get(i: Int): Int = data[i]

    operator fun set(i: Int, v: Int) {
        data[i] = v
    }

    fun toArray(): IntArray = data.copyOf(size)
}

class FloatList(initialCapacity: Int = 16) {
    private var data = FloatArray(initialCapacity)
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    operator fun get(i: Int): Float = data[i]

    fun toArray(): FloatArray = data.copyOf(size)
}
