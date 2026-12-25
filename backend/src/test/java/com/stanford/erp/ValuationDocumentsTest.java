package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/** Purchase receipts, corrections and returns, and what they do to the value of the stock. */
@AutoConfigureMockMvc
class ValuationDocumentsTest extends PurchasingTestSupport {

    private String received(String price, String quantity) throws Exception {
        String id = approved(line(widget, quantity, price, "16"));
        receiveOrder(id, "r-" + id, take(lineId(id, 0), quantity)).andExpect(status().isCreated());
        return id;
    }

    @Test
    void correctingAWronglyPricedReceiptRemovesExactlyItsValue() throws Exception {
        received("10", "10");
        String wrong = received("1000", "10");
        expectValue(widget, "20", "505.00", "10100.00");         // tax is not part of the cost
        takeBack(wrong, 0, "CORRECTION", "c", "10", "").andExpect(status().isCreated());
        expectValue(widget, "10", "10.00", "100.00");
    }

    @Test
    void aReturnFallsBackToTheAverageWhenTheStockIsNoLongerWorthTheReceipt() throws Exception {
        String dear = received("100", "10");
        received("1", "10");
        call(post(stock(company1, "issues")), admin, tenantA, move(widget, w1, "10", null, null)).andExpect(status().isCreated());
        expectValue(widget, "10", "50.50", "505.00");
        takeBack(dear, 0, "RETURN", "x", "9", ",\"replacementExpected\":false").andExpect(status().isCreated());
        expectValue(widget, "1", "50.50", "50.50");
    }
}
