package com.stanford.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Real parallel requests against a real PostgreSQL. */
@AutoConfigureMockMvc
class StockCountConcurrencyTest extends StockCountTestSupport {

    private static int code(ResultActions r) {
        return r.andReturn().getResponse().getStatus();
    }

    @Test
    void onlyOneOfManyStartsWins() throws Exception {
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String json = startJson(w1, "s" + i);
            jobs.add(() -> code(call(post(counts("")), counter, tenantA, json)));
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 201)).isEqualTo(1);
        assertThat(count(statuses, 409)).isEqualTo(9);
        String id = start(w2);   // the refused ones left no gap in the numbers
        assertThat(this.<String>read(id, "$.number")).endsWith("-00002");
    }

    @Test
    void approvingManyTimesAtOncePostsOnceWhileStockMoves() throws Exception {
        String id = start(w1);
        counted(id, widget, "7");
        counted(id, flour, "6");
        submitted(id);
        Integer version = read(id, "$.version");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            jobs.add(() -> code(call(post(counts("/" + id + "/approve")), approver, tenantA, "{\"version\":" + version + "}")));
            jobs.add(() -> code(call(post(stock(company1, "receipts")), admin, tenantA, arrive(widget, w1, "1", null, null))));
            jobs.add(() -> code(call(post(stock(company1, "receipts")), admin, tenantA, arrive(flour, w1, "1", null, null))));
        }
        List<Integer> statuses = inParallel(jobs);
        assertThat(count(statuses, 200)).isEqualTo(1);
        assertThat(count(statuses, 409)).isEqualTo(5);
        assertThat(count(statuses, 201)).isEqualTo(12);
        assertThat(onHand(widget, w1)).isEqualTo("13");      // 10 + 6 received - 3 missing
        assertThat(onHand(flour, w1)).isEqualTo("12.000");   // 5 + 6 received + 1 found
        expectConsistent();
    }

    /** Both found the same loss. If the hand correction gets in first, the count must notice, however close the race. */
    @Test
    void aHandCorrectionThatGetsInFirstStopsThePosting() throws Exception {
        receive(widget, w1, "50");   // every round can take two
        for (int round = 0; round < 8; round++) {
            String id = start(w1);
            String before = onHand(widget, w1);
            counted(id, widget, String.valueOf(Integer.parseInt(before) - 1));
            submitted(id);
            Integer version = read(id, "$.version");
            List<Integer> statuses = inParallel(List.of(
                    () -> code(call(post(counts("/" + id + "/approve")), approver, tenantA, "{\"version\":" + version + "}")),
                    () -> code(adjust(widget, "-1"))));
            boolean posted = statuses.get(0) == 200;
            assertThat(statuses.get(1)).isEqualTo(201);
            assertThat(onHand(widget, w1)).isEqualTo(String.valueOf(Integer.parseInt(before) - (posted ? 2 : 1)));
            if (!posted) {
                view(approver, id).andExpect(jsonPath("$.problems").value(1));
                act(approver, id, "send-back", ",\"reason\":\"again\"").andExpect(status().isOk());
                act(counter, id, "cancel", ",\"reason\":\"done\"").andExpect(status().isOk());
            }
        }
        expectConsistent();
    }

    @Test
    void peopleCountTheSameSheetTogetherAndNoneIsLostToASubmission() throws Exception {
        String id = start(w1);
        String widgetLine = line(id, widget, "id");
        String flourLine = line(id, flour, "id");
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String json = quantity(String.valueOf(i), 0);
            jobs.add(() -> code(record(counter, id, widgetLine, json)));
            jobs.add(() -> code(record(counter, id, flourLine, json)));
        }
        jobs.add(() -> code(call(post(counts("/" + id + "/submit")), counter, tenantA, "{\"version\":0,\"leaveUncounted\":true}")));
        List<Integer> statuses = inParallel(jobs);
        long recorded = count(statuses.subList(0, 12), 200);
        assertThat(recorded).isLessThanOrEqualTo(2);                 // at most one winner for each line
        assertThat(this.<Integer>read(id, "$.counted")).isEqualTo((int) recorded);
        assertThat(count(statuses, 500)).isZero();
        assertThat(count(statuses, 200) + count(statuses, 409)).isEqualTo(13);
    }
}
