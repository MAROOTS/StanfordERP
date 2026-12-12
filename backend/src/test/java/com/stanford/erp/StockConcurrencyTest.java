package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** Real parallel requests against a real PostgreSQL: the guarantees below are not "usually" true. */
@AutoConfigureMockMvc
class StockConcurrencyTest extends StockTestSupport {

    private List<Integer> inParallel(List<Callable<Integer>> jobs) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        try {
            CountDownLatch ready = new CountDownLatch(jobs.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> job : jobs) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return job.call();
                }));
            }
            ready.await();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(120, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Integer> post(String path, String json) {
        return () -> call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path), admin, tenantA, json)
                .andReturn().getResponse().getStatus();
    }

    private long count(List<Integer> statuses, int code) {
        return statuses.stream().filter(s -> s == code).count();
    }

    @Test
    void concurrentIssuesNeverSellMoreThanIsInStock() throws Exception {
        receive(widget, w1, "100");

        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            jobs.add(post(stock(company1, "issues"), move(widget, w1, "5", null, null)));
        }
        List<Integer> statuses = inParallel(jobs);

        assertThat(count(statuses, 201)).isEqualTo(20);   // 100 / 5
        assertThat(count(statuses, 409)).isEqualTo(10);   // everyone else was refused, cleanly
        assertThat(onHand(widget, w1)).isEqualTo("0");
        call(get(stock(company1, "movements") + "?size=100"), admin, tenantA, null)
                .andExpect(jsonPath("$.items.length()").value(21));   // the receipt plus the 20 accepted issues
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
    }

    @Test
    void oppositeTransfersAtTheSameTimeDoNotDeadlock() throws Exception {
        receive(widget, w1, "500");
        receive(widget, w2, "500");

        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            jobs.add(post(stock(company1, "transfers"), transferJson(widget, w1, w2, "1", null)));
            jobs.add(post(stock(company1, "transfers"), transferJson(widget, w2, w1, "1", null)));
        }
        List<Integer> statuses = inParallel(jobs);

        assertThat(count(statuses, 201)).isEqualTo(40);
        assertThat(onHand(widget, w1)).isEqualTo("500");
        assertThat(onHand(widget, w2)).isEqualTo("500");
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
    }

    @Test
    void tenRacingRetriesWithOneKeyPostExactlyOnce() throws Exception {
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            jobs.add(post(stock(company1, "receipts"), move(widget, w1, "7", null, "same-key")));
        }
        List<Integer> statuses = inParallel(jobs);

        assertThat(count(statuses, 201)).isEqualTo(1);                       // one winner
        assertThat(statuses).allMatch(s -> s == 201 || s == 200 || s == 409); // the rest replay or are told to retry
        assertThat(onHand(widget, w1)).isEqualTo("7");
        call(get(stock(company1, "movements")), admin, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
    }
}