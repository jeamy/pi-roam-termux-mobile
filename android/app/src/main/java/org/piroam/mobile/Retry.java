package org.piroam.mobile;

/** What a person's "try again" does to the tunnel. Taps in a row come to one attempt: the second finds the first at work. */
enum Retry {
    /** Nothing runs, it waits out its pause: start now. */
    START,
    /** It runs and brings nothing, as after a change of networks: end it and start another. */
    RENEW,
    /** It is just coming up, or works: leave it, the computer may be working on this phone through it. */
    LEAVE;

    /** As long as ssh may take to connect and sign in. */
    static final long COMING_UP_MS = 20_000;

    static Retry of(boolean alive, boolean ready, boolean answers, long ageMs) {
        if (!alive) return START;
        if (ready) return answers ? LEAVE : RENEW;
        return ageMs < COMING_UP_MS ? LEAVE : RENEW;
    }
}
