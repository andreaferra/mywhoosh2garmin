package com.mywhoosh2garmin.win.sync;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** Controllo automatico con tempi accorciati: parte, ripete, si ferma, si riprogramma, sopravvive a un errore. */
public class SchedulerTest {
    static int pass = 0, fail = 0;

    static void check(boolean c, String m) {
        System.out.println((c ? "   OK   " : "   FAIL ") + m);
        if (c) pass++; else fail++;
    }

    public static void main(String[] args) throws Exception {
        AtomicInteger runs = new AtomicInteger();
        AutoSyncScheduler s = new AutoSyncScheduler(() -> {
            if (runs.incrementAndGet() == 2) throw new RuntimeException("errore simulato");
        }, Duration.ofMillis(50));

        s.apply(false, Duration.ofMillis(100));
        check(s.nextRun().isEmpty(), "disattivato: nessun prossimo controllo");

        s.apply(true, Duration.ofMillis(100));
        check(s.nextRun().isPresent(), "attivato: prossimo controllo pianificato");
        Thread.sleep(480);
        int n = runs.get();
        check(n >= 3 && n <= 6, "eseguito più volte, anche dopo un errore (" + n + " esecuzioni)");

        s.apply(false, Duration.ofMillis(100));
        int stopped = runs.get();
        Thread.sleep(300);
        check(runs.get() == stopped && s.nextRun().isEmpty(), "fermato: nessuna esecuzione in più");

        s.apply(true, Duration.ofHours(6));
        Thread.sleep(200);
        check(runs.get() == stopped + 1, "riattivato: primo controllo dopo il ritardo iniziale");
        check(s.nextRun().isPresent() && s.nextRun().get().isAfter(java.time.Instant.now().plus(Duration.ofHours(5))),
                "poi il prossimo è tra ~6 ore");
        s.shutdown();

        System.out.println(pass + "/" + (pass + fail) + " controlli passati");
        System.exit(fail == 0 ? 0 : 1);
    }
}
