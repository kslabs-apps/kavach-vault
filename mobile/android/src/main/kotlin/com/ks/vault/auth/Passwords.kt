package com.ks.vault.auth

/** The rule for a new password (specs/plan.md, decision 3). The pattern's rule is the shared app lock's. */
object Passwords {
    const val MIN_LENGTH = 6

    fun longEnough(password: CharArray) = password.size >= MIN_LENGTH
}
