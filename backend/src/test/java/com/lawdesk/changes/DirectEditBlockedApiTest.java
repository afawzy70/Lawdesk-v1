package com.lawdesk.changes;

import static com.lawdesk.security.TestActors.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.lawdesk.documents.ArchiveFiles;
import com.lawdesk.documents.ArchiveTestSupport;
import com.lawdesk.security.Permission;

/**
 * LD-073: the first batch (case, stage, party, document) is edited or hidden directly only by a system administrator.
 * Everyone else, whatever else they may do on the case, gets 403 on every direct route and asks through the approval cycle.
 */
class DirectEditBlockedApiTest extends ArchiveTestSupport {

    private static final String CASE = """
            {"title":"A new title","caseType":"CIVIL","openedOn":"2020-01-01","version":0}""";
    private static final String STAGE = """
            {"courtId":"00000000-0000-4000-8000-000000000001","courtCaseNumber":"1","courtCaseYear":2020,"filingDate":"2020-01-01","version":0}""";
    private static final String DOCUMENT = "{\"title\":\"Another title\",\"version\":0}";
    private static final String REASON = "{\"reason\":\"a reason that is long enough\",\"version\":0}";

    /** The strongest account short of the system administrator: every permission the case screens use, and the case supervisor's too. */
    private RequestPostProcessor everyoneElse(UUID id) {
        return as(id, "legal-manager", Permission.CASE_VIEW, Permission.CASE_EDIT, Permission.PARTY_MANAGE,
                Permission.PROCEEDING_MANAGE, Permission.DOCUMENT_VIEW, Permission.DOCUMENT_MANAGE);
    }

    @Test
    void everyDirectRouteOfTheFirstBatchAnswers403ToAnyoneButTheSystemAdministrator() throws Exception {
        UUID researcher = user("Researcher");
        UUID caseId = newCase(researcher);
        UUID proceeding = firstInstance(caseId);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        UUID party = UUID.randomUUID();
        RequestPostProcessor other = everyoneElse(researcher);

        put(other, "/api/v1/cases/" + caseId, CASE).andExpect(status().isForbidden());
        put(other, "/api/v1/proceedings/" + proceeding, STAGE).andExpect(status().isForbidden());
        delete(other, "/api/v1/cases/" + caseId + "/parties/" + party + "?reason=a+reason+long+enough").andExpect(status().isForbidden());
        put(other, "/api/v1/documents/" + doc + "/classification", DOCUMENT).andExpect(status().isForbidden());
        post(other, "/api/v1/documents/" + doc + "/withdraw", REASON).andExpect(status().isForbidden());
        delete(other, "/api/v1/documents/" + doc + "?version=0&reason=a+reason+long+enough").andExpect(status().isForbidden());
        // the responsible researcher of the case is no exception
        put(member(researcher, Permission.CASE_VIEW, Permission.CASE_EDIT), "/api/v1/cases/" + caseId, CASE).andExpect(status().isForbidden());
        post(member(researcher), "/api/v1/documents/" + doc + "/withdraw", REASON).andExpect(status().isForbidden());

        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null", doc)).isOne();
        assertThat(jdbc.queryForObject("select title from legal_case where id = ?", String.class, caseId)).isNotEqualTo("A new title");
    }

    @Test
    void theSystemAdministratorStillEditsDirectlyAndTheDailyAdditionsStayOpenToEveryone() throws Exception {
        UUID researcher = user("Researcher");
        UUID admin = user("Admin");
        UUID caseId = newCase(researcher);
        UUID doc = attach(member(researcher), caseId, pdfFile("d.pdf", ArchiveFiles.pdfWithText("a filing")));
        // adding a document is a daily addition, and the researcher keeps it
        assertThat(doc).isNotNull();
        // the administrator is let through the permission check (the case itself is reached in administrator mode, as before)
        RequestPostProcessor administrator = as(admin, "admin", Permission.ROLE_MANAGE, Permission.CASE_VIEW, Permission.DOCUMENT_VIEW);
        put(administrator, "/api/v1/documents/" + doc + "/classification", DOCUMENT)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(403));
    }
}
