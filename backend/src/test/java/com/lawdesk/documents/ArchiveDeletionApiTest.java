package com.lawdesk.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.lawdesk.security.Permission;

/**
 * LD-055 (requirement 13): nothing is deleted for good except through the approved procedure: the document is first
 * withdrawn from the case file (reversible), then deleted by a holder of DOCUMENT_ARCHIVE_ADMIN who states why; the deletion
 * is logged without content and audited, and the database refuses any other delete.
 */
class ArchiveDeletionApiTest extends ArchiveTestSupport {

    private static final byte[] FIRST = ArchiveFiles.pdfWithText("the first text of the document");

    private UUID document(UUID caseId) throws Exception {
        UUID id = attach(everything(), caseId, pdfFile("memo.pdf", FIRST));
        upload(everything(), "/api/v1/documents/" + id + "/versions", pdfFile("memo2.pdf", ArchiveFiles.pdfWithText("the second text"))).andExpect(status().isCreated());
        return id;
    }

    private long version(UUID id) {
        return jdbc.queryForObject("select version from case_document where id = ?", Long.class, id);
    }

    private String withdraw(UUID id) {
        return "{\"reason\":\"filed in the wrong case\",\"version\":" + version(id) + "}";
    }

    @Test
    void withdrawingHidesTheDocumentButDeletesNothing() throws Exception {
        UUID caseId = newCase();
        UUID id = document(caseId);
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", withdraw(id)).andExpect(status().isNoContent());

        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is not null", id)).isOne();
        assertThat(count("select count(*) from document_version where document_id = ?", id)).isEqualTo(2);
        assertThat(count("select count(*) from document_version_content where version_id in (select id from document_version where document_id = ?)", id)).isEqualTo(2);
        get(everything(), "/api/v1/cases/" + caseId + "/documents").andExpect(jsonPath("$.totalItems").value(0));
        get(everything(), "/api/v1/documents").andExpect(jsonPath("$.totalItems").value(0));
        get(everything(), "/api/v1/cases/" + caseId + "/documents/withdrawn").andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].withdrawnReason").value("filed in the wrong case"));
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", withdraw(id)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DOCUMENT_WITHDRAWN"));
        assertThat(count("select count(*) from audit_event where action = 'DOCUMENT_WITHDRAW' and target_id = ?", id.toString())).isOne();
    }

    @Test
    void aReasonIsRequiredToWithdraw() throws Exception {
        UUID id = document(newCase());
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"  \",\"version\":" + version(id) + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("reason"));
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"x\"}").andExpect(status().isBadRequest());
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"x\",\"version\":99}").andExpect(status().isConflict());
    }

    @Test
    void aWithdrawnDocumentCanBeRestored() throws Exception {
        UUID caseId = newCase();
        UUID id = document(caseId);
        post(administrator(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"restored in the test\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.rule").value("DOCUMENT_NOT_WITHDRAWN"));
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", withdraw(id)).andExpect(status().isNoContent());
        post(administrator(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"restored in the test\"}").andExpect(status().isNoContent());
        get(everything(), "/api/v1/cases/" + caseId + "/documents").andExpect(jsonPath("$.totalItems").value(1));
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null and withdrawn_reason is null", id)).isOne();
    }

    @Test
    void onlyASystemAdministratorRestoresAndNeedsAReason() throws Exception {
        UUID id = document(newCase());
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", withdraw(id)).andExpect(status().isNoContent());
        post(everything(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"long enough reason\"}")
                .andExpect(status().isForbidden());
        post(administrator(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"short\"}")
                .andExpect(status().isBadRequest());
        post(administrator(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"long enough reason\"}")
                .andExpect(status().isNoContent());
        assertThat(count("select count(*) from audit_event where action = 'DOCUMENT_RESTORE' and reason = 'long enough reason'")).isPositive();
    }

    @Test
    void theDatabaseRefusesAnyDeleteOutsideTheProcedure() throws Exception {
        UUID id = document(newCase());
        assertThatThrownBy(() -> jdbc.update("delete from case_document where id = ?", id)).hasMessageContaining("deletion procedure");
        assertThatThrownBy(() -> jdbc.update("delete from document_version where document_id = ?", id)).hasMessageContaining("deletion procedure");
        assertThatThrownBy(() -> jdbc.update("delete from document_version_content")).hasMessageContaining("deletion procedure");
        assertThat(count("select count(*) from document_version where document_id = ?", id)).isEqualTo(2);
    }

    @Test
    void permanentDeletionIsDisabledAndTheWithdrawnDocumentStaysHiddenAndRestorable() throws Exception {
        UUID id = document(newCase());
        String body = "{\"reason\":\"wrongly filed; the original is kept in the court file\"}";
        post(everything(), "/api/v1/documents/" + id + "/permanent-deletion", body).andExpect(status().isForbidden());
        var admin = with(Permission.DOCUMENT_ARCHIVE_ADMIN, Permission.DOCUMENT_VIEW, Permission.CASE_VIEW);
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "/withdraw", withdraw(id)).andExpect(status().isNoContent());
        // LD-076 (owner decision): nothing is deleted for good, whoever asks and whatever the state of the document
        post(admin, "/api/v1/documents/" + id + "/permanent-deletion", body).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("PERMANENT_DELETION_DISABLED"));
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is not null", id)).isOne();
        assertThat(count("select count(*) from document_version where document_id = ?", id)).isEqualTo(2);
        post(administrator(), "/api/v1/documents/" + id + "/restore", "{\"version\":" + version(id) + ",\"reason\":\"restored in the test\"}").andExpect(status().isNoContent());
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is null", id)).isOne();
    }

    @Test
    void theDeletionLogOfEarlierDeletionsCannotBeChangedOrDeleted() throws Exception {
        UUID caseId = newCase();
        jdbc.update("""
                insert into document_deletion_log (document_id, case_id, title, file_name, media_type, version_count, sha256_list,
                                                   deleted_by, deleted_reason)
                values (gen_random_uuid(), ?, 't', 'f.pdf', 'application/pdf', 1, 'a', gen_random_uuid(), 'earlier deletion')""", caseId);
        assertThatThrownBy(() -> jdbc.update("update document_deletion_log set deleted_reason = 'other'")).hasMessageContaining("never changed");
        assertThatThrownBy(() -> jdbc.update("delete from document_deletion_log")).hasMessageContaining("deletion procedure");
    }

    @Test
    void theProcedureFollowsTheCaseAccessRule() throws Exception {
        UUID owner = user("Owner");
        UUID stranger = UUID.randomUUID();
        UUID caseId = newCase(owner);
        UUID id = attach(member(owner), caseId, pdfFile("memo.pdf", FIRST));
        long v = version(id);
        // Not visible: 404 for every step. Visible but not changeable: 403 for withdrawing.
        post(com.lawdesk.security.TestActors.administering(outsider(stranger)), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"x\",\"version\":" + v + "}").andExpect(status().isNotFound());
        post(com.lawdesk.security.TestActors.administering(viewer(stranger)), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"x\",\"version\":" + v + "}").andExpect(status().isForbidden());
        post(com.lawdesk.security.TestActors.administering(member(owner)), "/api/v1/documents/" + id + "/withdraw", "{\"reason\":\"x\",\"version\":" + v + "}").andExpect(status().isNoContent());
    }

    @Test
    void theOldDeleteCallStillAnswersButOnlyWithdraws() throws Exception {
        UUID caseId = newCase();
        UUID id = attach(everything(), caseId, pdfFile("memo.pdf", FIRST));
        delete(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "?version=0").andExpect(status().isBadRequest());
        delete(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + id + "?version=0&reason=filed%20in%20the%20wrong%20case").andExpect(status().isNoContent());
        assertThat(count("select count(*) from case_document where id = ? and withdrawn_at is not null", id)).isOne();
    }

    @Test
    void withdrawnDocumentsDoNotCountAgainstTheCaseLimit() throws Exception {
        UUID caseId = newCase();
        jdbc.update("update archive_setting set int_value = 1 where code = 'MAX_DOCUMENTS_PER_CASE'");
        UUID first = attach(everything(), caseId, pdfFile("1.pdf", FIRST));
        upload(everything(), "/api/v1/cases/" + caseId + "/documents", pdfFile("2.pdf", ArchiveFiles.pdfWithText("two"))).andExpect(status().isUnprocessableContent());
        post(com.lawdesk.security.TestActors.administering(everything()), "/api/v1/documents/" + first + "/withdraw", withdraw(first)).andExpect(status().isNoContent());
        attach(everything(), caseId, pdfFile("2.pdf", ArchiveFiles.pdfWithText("two")));
        // Restoring the first would exceed the limit now.
        post(administrator(), "/api/v1/documents/" + first + "/restore", "{\"version\":" + version(first) + ",\"reason\":\"restored in the test\"}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.rule").value("DOCUMENT_LIMIT_REACHED"));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor administrator() {
        return with(com.lawdesk.security.Permission.values());
    }
}
