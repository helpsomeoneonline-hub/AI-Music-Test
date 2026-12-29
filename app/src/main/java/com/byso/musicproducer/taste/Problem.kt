package com.byso.musicproducer.taste

import com.byso.musicproducer.diag.Diag

/** What went wrong and what to do about it, in plain words. */
data class Problem(val what: String, val fix: String) {
    companion object {
        fun of(e: Throwable): Problem { val (why, fix) = Diag.explain("", e); return Problem(if (e is AiProblem || e.javaClass == java.io.IOException::class.java) e.message ?: why else why, fix) }
    }
}
