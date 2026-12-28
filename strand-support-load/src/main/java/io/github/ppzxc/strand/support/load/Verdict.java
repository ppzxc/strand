package io.github.ppzxc.strand.support.load;

enum Verdict {
    PASS("통과", 0),
    VIOLATED("위반", 1),
    INCONCLUSIVE("판정 불가", 1);

    private final String korean;
    private final int exit;

    Verdict(final String korean, final int exit) {
        this.korean = korean;
        this.exit = exit;
    }

    String label() {
        return korean;
    }

    int exitCode() {
        return exit;
    }
}
