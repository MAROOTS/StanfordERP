package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** Real parallel requests against a real PostgreSQL. */
@AutoConfigureMockMvc
class SalesConcurrencyTest extends SalesTestSupport {

    private Callable<Integer> confirming(String id) {
        return () -> call(post(api("sales-orders/" + id + "/confirm")), seller, tenantA, "{\"version\":0}")
                .andReturn().getResponse().getStatus();
    }

    private Callable<Integer> moving(String path, String json) {
        return () -> call(post(stock(company1, path)), admin, tenantA, json).andReturn().getResponse().getStatus();
    }

    @Test
    void parallelOrdersAreNeverPromisedTheSameUnits() throws Exception {
        receive(widget, w1, "50");
        List<String> ids = new ArrayList<>();
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(widgets("7"));
            jobs.add(confirming(ids.get(i)));
        }
        assertThat(count(inParallel(jobs), 200)).isEqualTo(12);
        BigDecimal promised = BigDecimal.ZERO;
        for (String id : ids) {
            promised = promised.add(new BigDecimal(this.<String>read(id, "$.lines[0].reservedQuantity")));
        }
        assertThat(promised).isEqualByComparingTo("50");
        expectStock(widget, "50", "50", "0");
    }

    @Test
    void reservingRacesFairlyWithStockLeaving() throws Exception {
        receive(widget, w1, "30");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            jobs.add(confirming(widgets("5")));
            jobs.add(moving("issues", move(widget, w1, "5", null, null)));
        }
        List<Integer> statuses = inParallel(jobs);
        long issued = count(statuses, 201);
        assertThat(count(statuses, 200)).isEqualTo(6);
        assertThat(issued + count(statuses, 409)).isEqualTo(6);
        String left = String.valueOf(30 - 5 * issued);
        expectStock(widget, left, left, "0");   // whatever was not issued ended up promised, never both
    }

    @Test
    void shippingTheSameReservationAtOnceShipsItOnce() throws Exception {
        receive(widget, w1, "20");
        String id = confirmed(line(widget, "20", null, "0"));
        String line = read(id, "$.lines[0].id");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String key = "s" + i;
            jobs.add(() -> ship(id, key, take(line, "5")).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(4);
        assertThat(count(statuses, 409)).isEqualTo(4);
        expectStock(widget, "0", "0", "0");
        expectLine(id, "SHIPPED", "20", "0", "0");
    }

    @Test
    void ordersWithTheSameProductsInOppositeOrderDoNotDeadlock() throws Exception {
        receive(widget, w1, "100");
        receive(flour, w1, "100");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String id = i % 2 == 0 ? draft(line(widget, "1", "1", "0"), line(flour, "1", "1", "0"))
                    : draft(line(flour, "1", "1", "0"), line(widget, "1", "1", "0"));
            jobs.add(i % 3 != 0 ? confirming(id) : () -> {
                confirming(id).call();
                return act(id, "cancel", ",\"reason\":\"x\"").andReturn().getResponse().getStatus();
            });
        }
        assertThat(count(inParallel(jobs), 200)).isEqualTo(12);
        expectStock(widget, "100", "8", "92");
        expectStock(flour, "100.000", "8.000", "92.000");
    }
}
