package com.lawdesk.courts;

import static com.lawdesk.security.TestActors.as;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.lawdesk.security.Permission;

/** Reading, searching and filtering the imported circuits (Arabic search, filters, sitting days, venue). */
class CircuitQueryApiTest extends CircuitTestSupport {

    static final String CIRCUITS = "/api/v1/circuits";

    @BeforeEach
    void imported() throws Exception {
        apply(fixture());
    }

    private org.springframework.test.web.servlet.ResultActions search(String query) throws Exception {
        return mvc.perform(get(CIRCUITS + query).with(as(Permission.COURT_VIEW)));
    }

    @Test
    void listsCircuitsWithTheirCourtVenueAndSittingDays() throws Exception {
        search("?q=الجزائية الأولي&level=APPEAL")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].nameAr").value("الدائرة الجزائية الأولي"))
                .andExpect(jsonPath("$.items[0].courtNameAr").value("محكمة الاستئناف"))
                .andExpect(jsonPath("$.items[0].level").value("APPEAL"))
                .andExpect(jsonPath("$.items[0].venueHall").value("قصر العدل الجديد - قاعة 102 - الدور 13"))
                .andExpect(jsonPath("$.items[0].sittingDays").value("الأحد 9:30 ص + الاثنين 9:30 ص"))
                .andExpect(jsonPath("$.items[0].memberCount").value(3))
                .andExpect(jsonPath("$.items[0].sourceYear").value(YEAR));
    }

    @Test
    void missingVenueAndNotesAreNullNotGuessed() throws Exception {
        search("?q=تجاري مدني جزئي حولي").andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].venueHall").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.items[0].notes").value(Matchers.nullValue()));
    }

    @Test
    void arabicSearchIgnoresHamzaAlefYaDiacriticsAndTatweel() throws Exception {
        // Stored "الأولي" (ya); the user types the dictionary spelling "الأولى" or with a plain alef.
        search("?q=الاولى").andExpect(jsonPath("$.totalItems").value(Matchers.greaterThanOrEqualTo(3)));
        search("?q=الإداريّة").andExpect(jsonPath("$.totalItems").value(Matchers.greaterThanOrEqualTo(2)));
        search("?q=غير موجود").andExpect(jsonPath("$.totalItems").value(0));
        search("?q=اداري").andExpect(jsonPath("$.items[*].circuitType").value(Matchers.hasItem("الإدارية")));
        search("?q=الجـزائيـة").andExpect(jsonPath("$.totalItems").value(Matchers.greaterThanOrEqualTo(3)));
    }

    @Test
    void filtersByCourtLevelCircuitTypeAndGovernorate() throws Exception {
        search("?level=CASSATION").andExpect(jsonPath("$.totalItems").value(3));
        search("?level=APPEAL&type=أسرة").andExpect(jsonPath("$.totalItems").value(2));
        search("?governorate=الفروانية").andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].governorate").value("الفروانية"));
        search("?level=FIRST_INSTANCE&type=الجنح").andExpect(jsonPath("$.totalItems").value(2));
        search("?level=APPEAL&governorate=الفروانية&type=أسرة").andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void repeatedNumbersAreDistinctRowsWithDistinctIds() throws Exception {
        search("?level=APPEAL&type=أسرة")
                .andExpect(jsonPath("$.items[0].circuitNumber").value(1))
                .andExpect(jsonPath("$.items[1].circuitNumber").value(1))
                .andExpect(jsonPath("$.items[*].id").value(Matchers.hasSize(2)));
    }

    @Test
    void exposesTheValuesTheFiltersOffer() throws Exception {
        mvc.perform(get(CIRCUITS + "/filters").with(as(Permission.COURT_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.governorates").value(Matchers.hasItems("العاصمة", "حولي", "الفروانية")))
                .andExpect(jsonPath("$.types[?(@.level=='CASSATION')].values[*]")
                        .value(Matchers.hasItems("الدوائر الجزائية", "الدوائر التجارية")))
                .andExpect(jsonPath("$.sourceYears").value(Matchers.contains(YEAR)));
    }

    @Test
    void circuitsOfOneCourtAndPermissions() throws Exception {
        String court = jdbc.queryForObject("select id::text from court where level = 'CASSATION'", String.class);
        mvc.perform(get(CIRCUITS).param("courtId", court).with(as(Permission.COURT_VIEW)))
                .andExpect(jsonPath("$.totalItems").value(3));
        mvc.perform(get(CIRCUITS).with(as(Permission.TASK_VIEW))).andExpect(status().isForbidden());
        mvc.perform(get(CIRCUITS)).andExpect(status().is4xxClientError());
    }
}
