package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link Kept} promises: a value being made is made once however many ask for it meanwhile,
 * whatever the rule for keeping what was made lets go of in the time, and what failed is kept
 * nowhere.
 */
class WhatIsBeingMadeIsMadeOnceHoweverManyAskTest {

    /**
     * A value held being made while more keys than are kept are made and kept, and then asked for
     * again, is waited for and not made a second time: the one map a cache held both in let the
     * last few it kept drop one still being made.
     */
    @Test
    void oneBeingMadeIsWaitedForWhateverIsKeptMeanwhile() throws Exception {
        Kept<String, String> kept = Kept.lastFew(2);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch let = new CountDownLatch(1);
        AtomicInteger made = new AtomicInteger();
        Kept.Making<String, String> held = key -> {
            made.incrementAndGet();
            started.countDown();
            assertThat(let.await(10, TimeUnit.SECONDS)).isTrue();
            return key;
        };
        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> made("held", kept,
                held));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        for (String key : new String[] {"a", "b", "c"}) {
            kept.of(key, it -> it);
        }
        CompletableFuture<String> again = new CompletableFuture<>();
        Thread asking = Thread.ofPlatform().start(() -> {
            try {
                again.complete(made("held", kept, held));
            } catch (Throwable failed) {
                again.completeExceptionally(failed);
            }
        });
        try {
            // Blocked before the one being made is let go: waiting on it, or, were it being made
            // a second time, waiting to be let go as the first is, which the count below says.
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (asking.getState() != Thread.State.WAITING
                    && asking.getState() != Thread.State.TIMED_WAITING && !again.isDone()) {
                assertThat(until - System.nanoTime()).as("the second asking blocked").isPositive();
                Thread.onSpinWait();
            }
        } finally {
            let.countDown();
        }

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("held");
        assertThat(again.get(10, TimeUnit.SECONDS)).isEqualTo("held");
        assertThat(made).as("times the held key was made").hasValue(1);
    }

    @Test
    void whatFailedIsKeptNowhereAndFailsAgainForTheNextToAsk() throws Exception {
        Kept<String, String> kept = Kept.every();
        AtomicInteger tried = new AtomicInteger();
        Kept.Making<String, String> failing = key -> {
            tried.incrementAndGet();
            throw new IOException("refused " + key);
        };

        assertThatThrownBy(() -> kept.of("k", failing)).isInstanceOf(IOException.class)
                .hasMessage("refused k");
        assertThatThrownBy(() -> kept.of("k", failing)).isInstanceOf(IOException.class);
        assertThat(tried).hasValue(2);
        assertThat(kept.of("k", it -> "made")).isEqualTo("made");
    }

    private static String made(String key, Kept<String, String> kept,
                               Kept.Making<String, String> making) {
        try {
            return kept.of(key, making);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
