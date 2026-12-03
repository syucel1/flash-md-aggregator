/**
 * 360T market data adapter. 360T is a multi-bank platform: each bank (LP) streams its own full
 * amount ladder per pair, so a 35=W here is one LP's ladder, not a venue book. The adapter maps
 * provider ids to configured LPs, drops non-firm rungs, and withdraws every live stream when the
 * session drops. Package name can't start with a digit, hence t360.
 */
package com.turing.md.adapter.t360;
