package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** Real parallel requests against a real PostgreSQL. */
@AutoConfigureMockMvc
class LotConcurrencyTest extends SalesTestSupport {

    private Callable<Integer> send(String kind, String json) {
        return () -> call(post(stock(company1, kind)), admin, tenantA, json).andReturn().getResponse().getStatus();
    }

    @Test
    void oneSerialNumberCanOnlyArriveOnceAndLeaveOnce() throws Exception {
        String laptop = createProduct("LAP-1", "Laptop", pcs, "GOODS", "SERIAL");
        receiveLots(laptop, w1, "3", "SN-A", "SN-B", "SN-C");
        List<Callable<Integer>> arrive = new ArrayList<>();
        List<Callable<Integer>> leave = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            arrive.add(send("receipts", withLots(arrive(laptop, i % 2 == 0 ? w1 : w2, "1", null, null), "SN-1")));
            leave.add(send(i % 2 == 0 ? "issues" : "transfers", i % 2 == 0 ? withLots(move(laptop, w1, "1", null, null), "SN-A")
                    : withLots(transferJson(laptop, w1, w2, "1", null), "SN-A")));
        }
        List<Integer> arrived = inParallel(arrive);
        assertThat(count(arrived, 201)).isEqualTo(1);
        assertThat(count(arrived, 409)).isEqualTo(7);
        List<Integer> left = inParallel(leave);
        assertThat(count(left, 201)).isEqualTo(1);
        assertThat(count(left, 409)).isEqualTo(7);
        expectConsistent();
    }

    @Test
    void aBatchIsNeverOverdrawnAndTransfersDoNotDeadlock() throws Exception {
        receiveLots(tracked, w1, "20", "B1/5", "B2/15");
        receiveLots(tracked, w2, "15", "B2/15");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            jobs.add(send("issues", withLots(move(tracked, w1, "1", null, null), "B1/1")));      // 9 want one, 5 can have it
            jobs.add(send("transfers", withLots(transferJson(tracked, w1, w2, "1", null), "B2/1")));
            jobs.add(send("transfers", withLots(transferJson(tracked, w2, w1, "1", null), "B2/1")));
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(5 + 18);
        assertThat(count(statuses, 409)).isEqualTo(4);
        assertThat(inStock(tracked, w1)).containsExactly("B2/15");
        expectConsistent();
    }

    @Test
    void aBatchNobodyKnewIsAddedOnceByManyReceipts() throws Exception {
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            jobs.add(send("receipts", withLots(arrive(tracked, i % 2 == 0 ? w1 : w2, "1", null, null), "NEW/1/" + day(30))));
        }
        assertThat(count(inParallel(jobs), 201)).isEqualTo(8);
        assertThat(inStock(tracked, w1)).containsExactly("NEW/4");
        expectConsistent();
    }

    /** The order waits for the receipt's lock. It must then see that what came in has expired, not just that it came. */
    @Test
    void expiredStockArrivingRightNowIsNotPromised() throws Exception {
        receiveLots(tracked, w1, "1", "OLD/1/" + day(-3));
        for (int round = 0; round < 8; round++) {
            String id = draft(line(tracked, "50", "5", "0"));
            List<Integer> statuses = inParallel(List.of(
                    send("receipts", withLots(arrive(tracked, w1, "5", null, null), "OLD/5")),
                    () -> act(id, "confirm", "").andReturn().getResponse().getStatus()));
            assertThat(statuses).containsExactly(201, 200);
            expectLine(id, "CONFIRMED", "0", "0", "50");
        }
    }

    private void expectConsistent() throws Exception {
        call(get(stock(company1, "reconciliation")), admin, tenantA, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consistent").value(true));
        expectValuesConsistent();
    }
}
