package com.lawdesk.complaints;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.jayway.jsonpath.JsonPath;
import com.lawdesk.security.Permission;
import com.lawdesk.platform.PostgresTestSupport;

/** LD-064 (program document, second part): the complaint life cycle and who sees a complaint. Synthetic data only. */
@SpringBootTest
@AutoConfigureMockMvc
class ComplaintApiTest extends PostgresTestSupport {

    private static final String URL = "/api/v1/complaints";
    private static final UUID RESEARCHER = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    private static final UUID COLLEAGUE = UUID.fromString("00000000-0000-4000-8000-0000000000d2");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-0000000000d3");
    private static final UUID TECHNICAL = UUID.fromString("00000000-0000-4000-8000-0000000000d4");
    private static final byte[] PDF = "%PDF-1.4 synthetic".getBytes(StandardCharsets.ISO_8859_1);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void people() {
        person(RESEARCHER, "cmp.researcher", "LEGAL_STAFF");
        person(COLLEAGUE, "cmp.colleague", "LEGAL_STAFF");
        person(MANAGER, "cmp.manager", "LEGAL_MANAGER");
        person(TECHNICAL, "cmp.technical", "ADMIN");
    }

    @AfterEach
    void clean() {
        jdbc.update("delete from notification where type like 'COMPLAINT%'");
        jdbc.execute("truncate complaint_alert_setting, complaint_referral_draft, complaint_grievance_decision, complaint_archive_decision, complaint_document,"
                + " complaint_request, complaint_session, complaint_status_history, complaint_access, complaint_respondent, complaint");
        for (UUID id : new UUID[] {RESEARCHER, COLLEAGUE, MANAGER, TECHNICAL}) {
            jdbc.update("delete from user_role where user_id = ?", id);
            jdbc.update("delete from app_user where id = ?", id);
        }
    }

    private void person(UUID id, String username, String role) {
        jdbc.update("insert into app_user (id, username, email, display_name, password_hash, created_by, updated_by)"
                + " values (?, ?, ?, ?, 'x', ?, ?)", id, username, username + "@example.invalid", username, id, id);
        jdbc.update("insert into user_role (user_id, role_id) select ?, id from app_role where code = ?", id, role);
    }

    private static RequestPostProcessor user(UUID id) {
        return as(id, "u", Permission.CASE_VIEW, Permission.CASE_EDIT);
    }

    private ResultActions send(UUID who, String path, String json) throws Exception {
        return mvc.perform(post(URL + path).with(user(who)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions read(UUID who, String id) throws Exception {
        return mvc.perform(get(URL + "/" + id).with(user(who)));
    }

    private static String complaint(UUID researcher, String incidentOn) {
        return """
                {"prosecution":"نيابة تجريبية","submittedOn":"2025-03-10","incidentSummary":"واقعة تجريبية","incidentOn":"%s",
                 "legalQualification":"TEST ONLY","researcherId":"%s",
                 "respondents":[{"name":"مشكو تجريبي","kind":"PERSON","identifier":"TEST-1"},{"name":"جهة تجريبية","kind":"ENTITY"}]}"""
                .formatted(incidentOn, researcher);
    }

    private String create() throws Exception {
        String body = send(RESEARCHER, "", complaint(RESEARCHER, "2025-03-01")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.summary.internalNumber").value(org.hamcrest.Matchers.startsWith("CMP-2025-")))
                .andExpect(jsonPath("$.respondents.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.summary.id");
    }

    private String upload(String id, String category) throws Exception {
        String body = mvc.perform(multipart(URL + "/" + id + "/documents").file(new MockMultipartFile("file", "decision.pdf",
                        "application/pdf", PDF)).param("category", category).with(user(RESEARCHER)).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        java.util.List<String> ids = JsonPath.read(body, "$.documents[?(@.category=='" + category + "')].id");
        return ids.getLast();
    }

    @Test
    void theComplaintFollowsInvestigationPreservationGrievanceDecisionAndClosure() throws Exception {
        String id = create();
        send(RESEARCHER, "/" + id + "/archive-decision", """
                {"reason":"r","decidedOn":"2025-04-01","authorityKnewOn":"2025-04-02","decisionDocumentId":"%s"}"""
                .formatted(UUID.randomUUID())).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_NOT_IN_INVESTIGATION"));
        send(RESEARCHER, "/" + id + "/sessions", """
                {"heldOn":"2025-03-20","attendees":"باحث تجريبي","proceedings":"جلسة تجريبية","nextOn":"2025-04-20"}""")
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("UNDER_INVESTIGATION"));
        String asked = send(RESEARCHER, "/" + id + "/requests",
                "{\"kind\":\"DOCUMENTS\",\"description\":\"طلب تجريبي\",\"requestedOn\":\"2025-03-21\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String request = JsonPath.read(asked, "$.requests[0].id");
        mvc.perform(put(URL + "/" + id + "/requests/" + request + "/response").with(user(RESEARCHER)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"respondedOn\":\"2025-03-25\",\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requests[0].respondedOn").value("2025-03-25"));

        String attachment = upload(id, "ATTACHMENT");
        String decisionBody = """
                {"reason":"سبب تجريبي","decidedOn":"2025-04-01","authorityKnewOn":"2025-04-03","decisionDocumentId":"%s"}""";
        send(RESEARCHER, "/" + id + "/archive-decision", decisionBody.formatted(attachment)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_DECISION_COPY_REQUIRED"));
        String copy = upload(id, "DECISION_COPY");
        send(RESEARCHER, "/" + id + "/archive-decision", decisionBody.formatted(copy)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.status").value("ARCHIVED"));

        String closeVersion = "{\"version\":%d}";
        int version = jdbc.queryForObject("select version from complaint where id = ?", Integer.class, UUID.fromString(id));
        send(RESEARCHER, "/" + id + "/close", closeVersion.formatted(version)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_CANNOT_CLOSE_YET"));
        assertThatThrownBy(() -> jdbc.update("update complaint set status = 'CLOSED'")).hasMessageContaining("cannot be closed yet");
        send(RESEARCHER, "/" + id + "/grievance-decision", "{\"decision\":\"NO_GRIEVANCE\",\"decidedOn\":\"2025-04-05\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("COMPLAINT_DECISION_DETAILS_REQUIRED"));
        send(RESEARCHER, "/" + id + "/grievance-decision", """
                {"decision":"NO_GRIEVANCE","reason":"سبب","approverName":"مدير تجريبي","decidedOn":"2025-04-05"}""")
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("ARCHIVED"));
        send(RESEARCHER, "/" + id + "/close", closeVersion.formatted(version)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.status").value("CLOSED"))
                .andExpect(jsonPath("$.history[*].toStatus").value(org.hamcrest.Matchers.contains(
                        "SUBMITTED", "UNDER_INVESTIGATION", "ARCHIVED", "CLOSED")));
        send(RESEARCHER, "/" + id + "/requests", "{\"kind\":\"OTHER\",\"description\":\"x\",\"requestedOn\":\"2025-04-06\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("COMPLAINT_CLOSED"));
        assertThatThrownBy(() -> jdbc.update("update complaint set status = 'ARCHIVED'")).hasMessageContaining("not reopened");
        assertThatThrownBy(() -> jdbc.update("delete from complaint_session")).hasMessageContaining("not deleted");
        assertThat(jdbc.queryForObject("select count(*) from audit_event where action = 'COMPLAINT_STATUS_CHANGE' and target_id = ?",
                Integer.class, id)).isEqualTo(3);
    }

    @Test
    void aGrievanceKeepsTheComplaintOpenAndAReferralDraftOpensNoCaseAndChangesNoStatus() throws Exception {
        String id = create();
        send(RESEARCHER, "/" + id + "/sessions", "{\"heldOn\":\"2025-03-20\",\"attendees\":\"a\",\"proceedings\":\"p\"}")
                .andExpect(status().isOk());
        int cases = jdbc.queryForObject("select count(*) from legal_case", Integer.class);
        mvc.perform(put(URL + "/" + id + "/referral-draft").with(user(RESEARCHER)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"referredOn\":\"2025-04-01\",\"charges\":\"TEST\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("UNDER_INVESTIGATION"))
                .andExpect(jsonPath("$.referral.missing").value(org.hamcrest.Matchers.contains("courtId", "courtCaseNumber")));
        assertThat(jdbc.queryForObject("select count(*) from legal_case", Integer.class)).isEqualTo(cases);

        String copy = upload(id, "DECISION_COPY");
        send(RESEARCHER, "/" + id + "/archive-decision", """
                {"reason":"r","decidedOn":"2025-04-02","authorityKnewOn":"2025-04-02","decisionDocumentId":"%s"}""".formatted(copy))
                .andExpect(status().isOk());
        send(RESEARCHER, "/" + id + "/grievance-decision", "{\"decision\":\"GRIEVANCE\",\"decidedOn\":\"2025-04-04\"}")
                .andExpect(status().isOk());
        int version = jdbc.queryForObject("select version from complaint where id = ?", Integer.class, UUID.fromString(id));
        send(RESEARCHER, "/" + id + "/close", "{\"version\":%d}".formatted(version)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_CANNOT_CLOSE_YET"));
    }

    @Test
    void aComplaintIsHiddenFromEveryoneNotConcernedWithItAndFromTheTechnicalAdministrator() throws Exception {
        String id = create();
        String document = upload(id, "COMPLAINT_COPY");
        for (UUID outsider : new UUID[] {COLLEAGUE, TECHNICAL}) {
            read(outsider, id).andExpect(status().is(outsider.equals(TECHNICAL) ? 403 : 404));
            mvc.perform(get(URL + "/" + id + "/documents/" + document + "/content").with(user(outsider)))
                    .andExpect(status().is(outsider.equals(TECHNICAL) ? 403 : 404));
            send(outsider, "/" + id + "/sessions", "{\"heldOn\":\"2025-03-20\",\"attendees\":\"a\",\"proceedings\":\"p\"}")
                    .andExpect(status().is(outsider.equals(TECHNICAL) ? 403 : 404));
        }
        mvc.perform(get(URL).with(user(COLLEAGUE))).andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get(URL).with(user(TECHNICAL))).andExpect(status().isForbidden());
        read(MANAGER, id).andExpect(status().isOk());

        send(RESEARCHER, "/" + id + "/access", "{\"userId\":\"%s\"}".formatted(TECHNICAL)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_NOT_A_LEGAL_MEMBER"));
        send(RESEARCHER, "/" + id + "/access", "{\"userId\":\"%s\"}".formatted(COLLEAGUE)).andExpect(status().isOk());
        read(COLLEAGUE, id).andExpect(status().isOk());
        mvc.perform(get(URL + "/" + id + "/documents/" + document + "/content").with(user(COLLEAGUE)))
                .andExpect(status().isOk()).andExpect(content().bytes(PDF))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(URL + "/" + id + "/access/" + COLLEAGUE)
                .with(user(RESEARCHER)).with(csrf())).andExpect(status().isOk());
        read(COLLEAGUE, id).andExpect(status().isNotFound());
    }

    @Test
    void invalidEntriesWriteNothing() throws Exception {
        send(RESEARCHER, "", complaint(RESEARCHER, "2025-03-11")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("COMPLAINT_DATE_ORDER"));
        send(RESEARCHER, "", complaint(TECHNICAL, "2025-03-01")).andExpect(status().isUnprocessableContent());
        String id = create();
        mvc.perform(multipart(URL + "/" + id + "/documents").file(new MockMultipartFile("file", "x.pdf", "application/pdf",
                        "not a pdf".getBytes(StandardCharsets.UTF_8))).param("category", "ATTACHMENT").with(user(RESEARCHER)).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from complaint", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from complaint_document", Integer.class)).isZero();
    }

    @Test
    void eachAlertIsOffUntilItsPeriodIsSetAndIsRaisedOnceToTheResearcher() throws Exception {
        String id = create();
        send(RESEARCHER, "/" + id + "/requests", "{\"kind\":\"WITNESSES\",\"description\":\"x\",\"requestedOn\":\"2025-03-21\"}")
                .andExpect(status().isOk());
        String next = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kuwait")).plusDays(2).toString();
        send(RESEARCHER, "/" + id + "/sessions",
                "{\"heldOn\":\"2025-03-20\",\"attendees\":\"a\",\"proceedings\":\"p\",\"nextOn\":\"%s\"}".formatted(next))
                .andExpect(status().isOk());
        String run = "/api/v1/complaint-alerts/run";
        String settings = "/api/v1/complaint-alerts/settings";

        mvc.perform(post(run).with(user(MANAGER)).with(csrf())).andExpect(status().isOk()).andExpect(jsonPath("$.sessions").value(0))
                .andExpect(jsonPath("$.unanswered").value(0)).andExpect(jsonPath("$.inactive").value(0));
        mvc.perform(put(settings).with(user(RESEARCHER)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(settings).with(user(TECHNICAL)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionDaysBefore\":3,\"unansweredAfterDays\":10,\"inactivityAfterDays\":30}"))
                .andExpect(status().isOk());
        mvc.perform(post(run).with(user(MANAGER)).with(csrf())).andExpect(status().isOk()).andExpect(jsonPath("$.sessions").value(1))
                .andExpect(jsonPath("$.unanswered").value(1))
                // everything about this complaint was recorded today
                .andExpect(jsonPath("$.inactive").value(0));
        mvc.perform(post(run).with(user(MANAGER)).with(csrf())).andExpect(jsonPath("$.sessions").value(0))
                .andExpect(jsonPath("$.unanswered").value(0));
        assertThat(jdbc.queryForList("select distinct user_id from notification where type like 'COMPLAINT%'", UUID.class))
                .containsExactly(RESEARCHER);

        // inactivity: the same complaint, untouched for longer than the period
        jdbc.execute("alter table complaint_session disable trigger user");
        for (String table : new String[] {"complaint_session", "complaint_request"}) {
            jdbc.update("update " + table + " set created_at = now() - interval '60 days'");
        }
        jdbc.execute("alter table complaint_session enable trigger user");
        jdbc.execute("alter table complaint_status_history disable trigger user");
        jdbc.update("update complaint_status_history set changed_at = now() - interval '60 days'");
        jdbc.execute("alter table complaint_status_history enable trigger user");
        mvc.perform(post(run).with(user(MANAGER)).with(csrf())).andExpect(jsonPath("$.inactive").value(1));
    }
}
