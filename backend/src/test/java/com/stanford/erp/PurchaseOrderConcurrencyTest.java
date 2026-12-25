package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** Real parallel requests against a real PostgreSQL. */
@AutoConfigureMockMvc
class PurchaseOrderConcurrencyTest extends PurchasingTestSupport {

    private Callable<Integer> receiving(String orderId, String key, String... lines) {
        return () -> receiveOrder(orderId, key, lines).andReturn().getResponse().getStatus();
    }

    private void assertReconciled() throws Exception {
        call(get(stock(company1, "reconciliation")), admin, tenantA, null).andExpect(jsonPath("$.consistent").value(true));
    }

    @Test
    void peopleReceivingTheSameOrderAtOnceNeverExceedIt() throws Exception {
        String id = approved(line(widget, "50", "1", "0"));
        String line = lineId(id, 0);
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            jobs.add(receiving(id, "k" + i, take(line, "10")));
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(5);
        assertThat(count(statuses, 409)).isEqualTo(7);
        assertThat(onHand(widget, w1)).isEqualTo("50");
        order(id).andExpect(jsonPath("$.status").value("RECEIVED")).andExpect(jsonPath("$.receipts.length()").value(5));
        assertReconciled();
    }

    @Test
    void racingRetriesOfOneReceiptPostOnce() throws Exception {
        String id = approved(line(widget, "50", "1", "0"));
        String line = lineId(id, 0);
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            jobs.add(receiving(id, "same", take(line, "7")));
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(1);
        assertThat(count(statuses, 200)).isEqualTo(9);   // the order lock makes every retry wait, then replay
        assertThat(onHand(widget, w1)).isEqualTo("7");
    }

    @Test
    void parallelReturnsNeverTakeBackMoreThanArrived() throws Exception {
        String id = approved(line(widget, "50", "1", "0"));
        receiveOrder(id, "in", take(lineId(id, 0), "20"));
        receive(widget, w1, "100");   // plenty on hand, so only the receipt itself can be the limit
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String kind = i % 2 == 0 ? "CORRECTION" : "RETURN";
            String key = "b" + i;
            jobs.add(() -> takeBack(id, 0, kind, key, "4", "").andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(5);
        assertThat(count(statuses, 409)).isEqualTo(7);
        assertThat(onHand(widget, w1)).isEqualTo("100");
        assertReconciled();
    }

    @Test
    void numbersHaveNoGapsOrDuplicatesEvenWhenSomeRequestsFail() throws Exception {
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            // Every third request passes the checks in Java and is refused by the database after taking a number.
            String body = i % 3 == 0 ? orderJson("\"idempotencyKey\":\"clash\"", line(widget, String.valueOf(i + 1), "1", "0"))
                    : orderJson(key(), line(widget, "1", "1", "0"));
            jobs.add(() -> call(post(orders(company1)), buyer, tenantA, body).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(17);   // 16 distinct keys plus one winner of the clash
        List<Integer> numbers = asContext(buyer.userId(), tenantA, () -> jdbc.queryForList(
                "select right(number, 5)::int from procurement.purchase_orders where company_id = ?::uuid order by 1",
                Integer.class, company1));
        assertThat(numbers).isEqualTo(IntStream.rangeClosed(1, 17).boxed().toList());
    }

    @Test
    void receiptsWithTheSameProductsInOppositeOrderDoNotDeadlock() throws Exception {
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String id = i % 2 == 0 ? approved(line(widget, "1", "1", "0"), line(flour, "1", "1", "0"))
                    : approved(line(flour, "1", "1", "0"), line(widget, "1", "1", "0"));
            jobs.add(receiving(id, "d" + i, take(lineId(id, 0), "1"), take(lineId(id, 1), "1")));
            // Manual receipts and transfers compete for the same balance rows without touching the number counter.
            jobs.add(() -> call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "1", null, null))
                    .andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(16);
        assertThat(onHand(widget, w1)).isEqualTo("16");
        assertThat(onHand(flour, w1)).isEqualTo("8.000");
        assertReconciled();
    }
}
