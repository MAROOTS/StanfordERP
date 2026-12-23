package com.stanford.erp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

@AutoConfigureMockMvc
class CustomerApiTest extends SalesTestSupport {

    private static String update(String name, String currency, String list, String status, int version) {
        return "{\"name\":\"" + name + "\",\"paymentTermsDays\":0,\"currency\":" + quoted(currency) + ",\"priceListId\":"
                + quoted(list) + ",\"status\":\"" + status + "\",\"version\":" + version + "}";
    }

    @Test
    void customersAreCreatedEditedSearchedAndArchived() throws Exception {
        String id = idOf(call(post(api("customers")), seller, tenantA, customerJson("shop", null, null)));
        call(get(api("customers") + "?q=shop"), seller, tenantA, null).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].code").value("SHOP")).andExpect(jsonPath("$.items[0].currency").value("KES"));
        call(post(api("customers")), seller, tenantA, customerJson("SHOP", null, null)).andExpect(status().isConflict());
        call(put(api("customers/" + id)), seller, tenantA, update("Shop 2", null, null, "ARCHIVED", 0)).andExpect(status().isOk());
        call(put(api("customers/" + id)), seller, tenantA, update("Stale", null, null, "ACTIVE", 0)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("stale_version"));
        call(get(api("customers")), seller, tenantA, null).andExpect(jsonPath("$.items.length()").value(1));
        call(post(api("customers")), seller, tenantA, customerJson("X", null, null).replace("\"billingAddress\"", "\"email\":\"nope\",\"billingAddress\""))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_email"));
    }

    @Test
    void aPriceListMustBeInTheCustomersCurrency() throws Exception {
        String usd = createPriceList("EXPORT", "USD");
        call(post(api("customers")), seller, tenantA, customerJson("A", "KES", usd)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("price_list_currency"));
        call(post(api("customers")), seller, tenantA, customerJson("B", null, usd)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.currency").value("USD")).andExpect(jsonPath("$.priceListCode").value("EXPORT"));
        call(post(api("customers")), seller, tenantA, customerJson("C", "ZZZ", null)).andExpect(jsonPath("$.error").value("invalid_currency"));
        call(post(api("customers")), seller, tenantA, customerJson("D", null, UUID.randomUUID().toString()))
                .andExpect(jsonPath("$.error").value("unknown_price_list"));
    }

    @Test
    void anArchivedListIsKeptByItsCustomersButNotGivenToNewOnes() throws Exception {
        call(put(api("price-lists/" + retail)), seller, tenantA, "{\"name\":\"Retail\",\"status\":\"ARCHIVED\",\"version\":0}")
                .andExpect(status().isOk());
        call(post(api("customers")), seller, tenantA, customerJson("NEW", null, retail)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("price_list_archived"));
        call(put(api("customers/" + customer)), seller, tenantA, update("Renamed", null, retail, "ACTIVE", 0)).andExpect(status().isOk());
    }

    @Test
    void pricesAreSetChangedAndRemoved() throws Exception {
        setPrice(retail, flour, "1.234567").andExpect(status().isNoContent());
        setPrice(retail, flour, "99.5").andExpect(status().isNoContent());
        setPrice(retail, flour, "-1").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_price"));
        setPrice(retail, UUID.randomUUID().toString(), "1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_product"));
        call(get(api("price-lists/" + retail + "/prices")), seller, tenantA, null).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].sku").value("FLR-1")).andExpect(jsonPath("$.items[0].unitPrice").value("99.50"));
        call(delete(api("price-lists/" + retail + "/prices/" + flour)), seller, tenantA, null).andExpect(status().isNoContent());
        call(delete(api("price-lists/" + retail + "/prices/" + flour)), seller, tenantA, null).andExpect(status().isNotFound());
    }

    @Test
    void permissionsAndTenantsAreChecked() throws Exception {
        Actor reader = member(tenantA, "sales.customer.read");
        call(get(api("customers")), reader, tenantA, null).andExpect(status().isOk());
        call(post(api("customers")), reader, tenantA, customerJson("Z", null, null)).andExpect(status().isForbidden());
        call(get(api("price-lists")), reader, tenantA, null).andExpect(status().isForbidden());
        call(put(api("price-lists/" + retail + "/prices/" + widget)), reader, tenantA, "{\"unitPrice\":\"1\"}").andExpect(status().isForbidden());
        Actor intruder = member(tenantB, SELLER);
        call(get(api("customers")), intruder, tenantB, null).andExpect(status().isNotFound());
        String theirs = "/api/v1/companies/" + companyB;
        call(put(theirs + "/customers/" + customer), intruder, tenantB, update("Hi", null, null, "ACTIVE", 0)).andExpect(status().isNotFound());
        call(get(theirs + "/price-lists/" + retail + "/prices"), intruder, tenantB, null).andExpect(status().isNotFound());
        call(post(theirs + "/customers"), intruder, tenantB, customerJson("Q", null, retail)).andExpect(jsonPath("$.error").value("unknown_price_list"));
    }
}
