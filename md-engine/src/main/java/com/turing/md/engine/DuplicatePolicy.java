package com.turing.md.engine;

/**
 * How liquidity from the same LP reached through several venues counts towards effective size
 * (design doc 03 §6). Raw sizes and every contribution are always shown; only effective changes.
 */
public enum DuplicatePolicy {
    /** Treat members as independent (anonymous CLOBs, LP unknown). */
    SUM,
    /** Group counts as its best member: max of the members' cumulative effective. Default for FA streams. */
    MAX,
    /** Only the preferred venue's member counts; falls back to MAX if that member isn't there. */
    PREFER
}
