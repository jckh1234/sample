package com.example.ratelimit;

import java.util.function.LongSupplier;

final class ManualClock implements LongSupplier {
    private long now;

    ManualClock(long now) {
        this.now = now;
    }

    void set(long now) {
        this.now = now;
    }

    @Override
    public long getAsLong() {
        return now;
    }
}
