/**
 * LSEG Matching (the FX central limit order book formerly known as Reuters Matching) market data
 * adapter. FIX 4.4 initiator, full book by price or by order, recovery by snapshot request.
 *
 * <p>Pure pieces (settings, throttle, pacer, watchdog, session status fan-out) are separate from
 * the QuickFIX/J glue in {@link com.turing.md.adapter.lseg.LsegMatchingAdapter} so they can be
 * tested without a session.
 */
package com.turing.md.adapter.lseg;
