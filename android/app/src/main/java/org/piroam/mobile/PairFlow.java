package org.piroam.mobile;

/**
 * Where a pairing stands: look at the machine, have a person compare its key, pair. It is the process's, not a screen's,
 * so turning the phone neither loses nor repeats it. Every step names its attempt: an answer to an earlier one counts for
 * nothing. Main thread only.
 */
final class PairFlow {
    enum Step { IDLE, LOOKING, COMPARING, PAIRING }

    /** What the person entered; the password is kept in memory for the attempt alone. */
    static final class Wish {
        /** The tab's name; user@host; what the computer calls this phone. */
        final String title, target, name, password;
        /** The id of the computer paired again, or 0 for one more. */
        final int again;

        Wish(String title, String target, String name, String password, int again) { this.title = title; this.again = again; this.target = target; this.name = name; this.password = password; }
    }

    private Step step = Step.IDLE;
    private int attempt;
    private Wish wish;
    private String hostKey, print, trouble = "", link;
    private boolean done;

    Step step() { return step; }

    Wish wish() { return wish; }

    String hostKey() { return hostKey; }

    /** The key's fingerprint, to compare. */
    String print() { return print; }

    /** Why the last attempt failed, in its programs' words; stays until the next one or forgive(). */
    String trouble() { return trouble; }

    void forgive() { trouble = ""; }

    /** The number of a new attempt, or 0 while one is under way. */
    int begin(Wish next) {
        if (step != Step.IDLE) return 0;
        step = Step.LOOKING;
        wish = next;
        trouble = "";
        done = false;
        link = null;
        return ++attempt;
    }

    boolean found(int of, String key, String fingerprint) {
        if (of != attempt || step != Step.LOOKING) return false;
        step = Step.COMPARING;
        hostKey = key;
        print = fingerprint;
        return true;
    }

    /** The attempt to pair in, or 0 where none waits for the person's answer (a dialog of before). */
    int trust() {
        if (step != Step.COMPARING) return 0;
        step = Step.PAIRING;
        return attempt;
    }

    void refuse() { if (step == Step.COMPARING) end(); }

    boolean paired(int of, String signIn) {
        if (of != attempt || step != Step.PAIRING) return false;
        end();
        done = true;
        link = signIn;
        return true;
    }

    boolean failed(int of, String why) {
        if (of != attempt || step == Step.IDLE) return false;
        end();
        trouble = why == null || why.isEmpty() ? "?" : why;
        return true;
    }

    /** Once after a success. */
    boolean takeDone() { boolean was = done; done = false; return was; }

    String takeLink() { String was = link; link = null; return was; }

    private void end() {
        step = Step.IDLE;
        wish = null; // and the password with it
        hostKey = null;
        print = null;
    }
}
