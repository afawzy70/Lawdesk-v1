package com.lawdesk.proceedings;

import static com.lawdesk.security.TestActors.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;

/** LD-076: the capacity of the authority belongs to the stage; a cross appeal may hold both capacities. */
class StageCapacityApiTest extends JudicialApiTestSupport {

    private static String stage(String stage, UUID court, String number, String filed, UUID parent, String capacities) {
        return """
                {"stage":"%s","courtId":"%s","courtCaseNumber":"%s","courtCaseYear":2025,"filingDate":"%s","parentProceedingId":%s,
                 "authorityCapacities":%s}""".formatted(stage, court, number, filed, parent == null ? "null" : "\"" + parent + "\"", capacities);
    }

    @Test
    void firstInstanceTakesOneOfItsThreeCapacitiesAndRefusesTheOthers() throws Exception {
        UUID caseId = createCase("Capacity");
        UUID court = createCourt("FI-C1", "FIRST_INSTANCE");
        for (String intervener : new String[] {"[\"INTERVENER\"]", "[\"PLAINTIFF\"]", "[\"DEFENDANT\"]"}) {
            UUID other = createCase("Capacity " + intervener.replaceAll("[\\[\\]\"]", ""));
            mvc.perform(postProceeding(other, stage("FIRST_INSTANCE", court, "1" + intervener.hashCode(), "2025-01-10", null, intervener)))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.authorityCapacities[0]").value(intervener.replaceAll("[\\[\\]\"]", "")));
        }
        mvc.perform(postProceeding(caseId, stage("FIRST_INSTANCE", court, "2", "2025-01-10", null, "[\"APPELLANT\"]")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.rule").value("CAPACITY_NOT_FOR_STAGE"));
        mvc.perform(postProceeding(caseId, stage("FIRST_INSTANCE", court, "2", "2025-01-10", null, "[\"PLAINTIFF\",\"DEFENDANT\"]")))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(postProceeding(caseId, stage("FIRST_INSTANCE", court, "2", "2025-01-10", null, "[\"CHAIRMAN\"]")))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(postProceeding(caseId, stage("FIRST_INSTANCE", court, "3", "2025-01-10", null, "null")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.authorityCapacities").doesNotExist());
    }

    @Test
    void anAppealMayHoldBothCapacitiesAndACassationOneOfItsOwn() throws Exception {
        UUID caseId = createCase("Cross appeal");
        UUID first = createCourt("FI-C2", "FIRST_INSTANCE");
        UUID appealCourt = createCourt("AP-C2", "APPEAL");
        UUID cassationCourt = createCourt("CA-C2", "CASSATION");
        UUID firstInstance = UUID.fromString(JsonPath.read(mvc.perform(postProceeding(caseId,
                stage("FIRST_INSTANCE", first, "1", "2025-01-10", null, "[\"DEFENDANT\"]"))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id"));
        mvc.perform(postJudgment(firstInstance, judgment("2025-04-20", "AGAINST", null, false))).andExpect(status().isCreated());

        String appealBody = mvc.perform(postProceeding(caseId, stage("APPEAL", appealCourt, "10", "2025-05-01", firstInstance,
                        "[\"APPELLANT\",\"APPELLEE\"]")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.authorityCapacities.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        UUID appeal = UUID.fromString(JsonPath.read(appealBody, "$.id"));
        // the first stage keeps its own capacity
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/proceedings/" + firstInstance)
                .with(as(Permission.PROCEEDING_VIEW))).andExpect(jsonPath("$.authorityCapacities[0]").value("DEFENDANT"));
        mvc.perform(put("/api/v1/proceedings/" + appeal).with(as(Permission.PROCEEDING_MANAGE, Permission.ROLE_MANAGE)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"courtId":"%s","courtCaseNumber":"10","courtCaseYear":2025,"filingDate":"2025-05-01","version":0,
                                 "authorityCapacities":["APPELLEE"]}""".formatted(appealCourt)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.authorityCapacities.length()").value(1))
                .andExpect(jsonPath("$.authorityCapacities[0]").value("APPELLEE"));
        mvc.perform(postJudgment(appeal, judgment("2025-08-01", "AGAINST", null, false))).andExpect(status().isCreated());
        mvc.perform(postProceeding(caseId, stage("CASSATION", cassationCourt, "20", "2025-09-01", appeal, "[\"PETITIONER\"]")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.authorityCapacities[0]").value("PETITIONER"));
        mvc.perform(postProceeding(caseId, stage("CASSATION", cassationCourt, "21", "2025-09-02", appeal, "[\"APPELLANT\"]")))
                .andExpect(status().isUnprocessableEntity());
    }
}
