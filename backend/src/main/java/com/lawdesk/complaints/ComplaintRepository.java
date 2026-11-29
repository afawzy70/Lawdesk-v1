package com.lawdesk.complaints;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables of LD-064. Every read that lists complaints carries the visibility condition; writers lock the complaint row. */
@Repository
class ComplaintRepository {

    /**
     * Who may see a complaint: the legal affairs manager, its responsible researcher, the person who recorded it and those given
     * access. The caller has already established that the user is a member of the legal department.
     */
    private static final String VISIBLE = """
             (exists (select 1 from user_role ur join app_role r on r.id = ur.role_id
                      where ur.user_id = :user and r.code = 'LEGAL_MANAGER')
              or c.researcher_id = :user or c.created_by = :user
              or exists (select 1 from complaint_access a where a.complaint_id = c.id and a.user_id = :user and a.revoked_at is null))""";

    private static final String SUMMARY = """
            select c.*, u.display_name as researcher_name from complaint c left join app_user u on u.id = c.researcher_id""";

    record Row(UUID id, String status, LocalDate submittedOn, long version, UUID researcherId) {
    }

    private final JdbcClient jdbc;

    ComplaintRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static ComplaintRequests.Summary summary(ResultSet rs) throws SQLException {
        LocalDate submitted = rs.getObject("submitted_on", LocalDate.class);
        return new ComplaintRequests.Summary(rs.getObject("id", UUID.class),
                "CMP-%d-%05d".formatted(submitted.getYear(), rs.getLong("number_seq")), rs.getString("prosecution_number"),
                rs.getObject("prosecution_year", Integer.class), rs.getString("prosecution"), submitted, rs.getString("status"),
                rs.getObject("researcher_id", UUID.class), rs.getString("researcher_name"));
    }

    List<ComplaintRequests.Summary> list(UUID user, String status, int limit, long offset) {
        return jdbc.sql(SUMMARY + " where" + VISIBLE + " and (cast(:status as varchar) is null or c.status = :status)"
                        + " order by c.submitted_on desc, c.number_seq desc limit :limit offset :offset")
                .param("user", user).param("status", status).param("limit", limit).param("offset", offset)
                .query((rs, n) -> summary(rs)).list();
    }

    long count(UUID user, String status) {
        return jdbc.sql("select count(*) from complaint c where" + VISIBLE + " and (cast(:status as varchar) is null or c.status = :status)")
                .param("user", user).param("status", status).query(Long.class).single();
    }

    boolean visible(UUID complaint, UUID user) {
        return jdbc.sql("select exists (select 1 from complaint c where c.id = :id and" + VISIBLE + ")")
                .param("id", complaint).param("user", user).query(Boolean.class).single();
    }

    Optional<Row> lock(UUID id) {
        return jdbc.sql("select id, status, submitted_on, version, researcher_id from complaint where id = :id for update")
                .param("id", id)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getLong(4),
                        rs.getObject(5, UUID.class)))
                .optional();
    }

    UUID insert(ComplaintRequests.Complaint c, UUID actor) {
        return fields(jdbc.sql("""
                insert into complaint (prosecution_number, prosecution_year, prosecution, submitted_on, incident_summary, incident_on,
                                       legal_qualification, researcher_id, created_by, updated_by)
                values (:number, :year, :prosecution, :submitted, :summary, :incident, :qualification, :researcher, :actor, :actor)
                returning id"""), c).param("actor", actor).query(UUID.class).single();
    }

    int update(UUID id, ComplaintRequests.Complaint c, UUID actor) {
        return fields(jdbc.sql("""
                update complaint set prosecution_number = :number, prosecution_year = :year, prosecution = :prosecution,
                       submitted_on = :submitted, incident_summary = :summary, incident_on = :incident,
                       legal_qualification = :qualification, researcher_id = :researcher, version = version + 1, updated_at = now(),
                       updated_by = :actor
                where id = :id and version = :version"""), c).param("id", id).param("version", c.version()).param("actor", actor).update();
    }

    private static JdbcClient.StatementSpec fields(JdbcClient.StatementSpec spec, ComplaintRequests.Complaint c) {
        return spec.param("number", blankToNull(c.prosecutionNumber())).param("year", c.prosecutionYear())
                .param("prosecution", c.prosecution().strip()).param("submitted", c.submittedOn())
                .param("summary", c.incidentSummary().strip()).param("incident", c.incidentOn())
                .param("qualification", c.legalQualification().strip()).param("researcher", c.researcherId());
    }

    void setStatus(UUID id, String from, String to, UUID actor) {
        jdbc.sql("update complaint set status = :to, version = version + 1, updated_at = now(), updated_by = :actor where id = :id")
                .param("id", id).param("to", to).param("actor", actor).update();
        history(id, from, to, actor);
    }

    void history(UUID id, String from, String to, UUID actor) {
        jdbc.sql("insert into complaint_status_history (complaint_id, from_status, to_status, changed_by) values (:id, :from, :to, :actor)")
                .param("id", id).param("from", from).param("to", to).param("actor", actor).update();
    }

    void addRespondent(UUID complaint, ComplaintRequests.Respondent r, UUID actor) {
        jdbc.sql("insert into complaint_respondent (complaint_id, name, kind, identifier, created_by) values (:c, :name, :kind, :id, :actor)")
                .param("c", complaint).param("name", r.name().strip()).param("kind", r.kind().name())
                .param("id", blankToNull(r.identifier())).param("actor", actor).update();
    }

    int removeRespondent(UUID complaint, UUID respondent, String reason) {
        return jdbc.sql("""
                        update complaint_respondent set removed_reason = :reason
                        where id = :id and complaint_id = :c and removed_reason is null""")
                .param("id", respondent).param("c", complaint).param("reason", reason).update();
    }

    void grant(UUID complaint, UUID user, UUID actor) {
        jdbc.sql("""
                        insert into complaint_access (complaint_id, user_id, granted_by) values (:c, :user, :actor)
                        on conflict (complaint_id, user_id)
                        do update set granted_at = now(), granted_by = :actor, revoked_at = null, revoked_by = null""")
                .param("c", complaint).param("user", user).param("actor", actor).update();
    }

    int revoke(UUID complaint, UUID user, UUID actor) {
        return jdbc.sql("""
                        update complaint_access set revoked_at = now(), revoked_by = :actor
                        where complaint_id = :c and user_id = :user and revoked_at is null""")
                .param("c", complaint).param("user", user).param("actor", actor).update();
    }

    void addSession(UUID complaint, ComplaintRequests.Session s, UUID actor) {
        jdbc.sql("""
                        insert into complaint_session (complaint_id, held_on, attendees, proceedings, next_on, required_before, created_by)
                        values (:c, :held, :attendees, :proceedings, :next, :required, :actor)""")
                .param("c", complaint).param("held", s.heldOn()).param("attendees", s.attendees().strip())
                .param("proceedings", s.proceedings().strip()).param("next", s.nextOn())
                .param("required", blankToNull(s.requiredBefore())).param("actor", actor).update();
    }

    void addRequest(UUID complaint, ComplaintRequests.ProsecutionRequest r, UUID actor) {
        jdbc.sql("""
                        insert into complaint_request (complaint_id, kind, description, requested_on, created_by)
                        values (:c, :kind, :description, :on, :actor)""")
                .param("c", complaint).param("kind", r.kind().name()).param("description", r.description().strip())
                .param("on", r.requestedOn()).param("actor", actor).update();
    }

    Optional<LocalDate> requestedOn(UUID complaint, UUID request) {
        return jdbc.sql("select requested_on from complaint_request where id = :id and complaint_id = :c")
                .param("id", request).param("c", complaint).query(LocalDate.class).optional();
    }

    int respond(UUID request, ComplaintRequests.Response r) {
        return jdbc.sql("""
                        update complaint_request set responded_on = :on, response_note = :note, version = version + 1
                        where id = :id and version = :version""")
                .param("id", request).param("on", r.respondedOn()).param("note", blankToNull(r.note())).param("version", r.version())
                .update();
    }

    UUID addDocument(UUID complaint, String category, String title, String fileName, String mediaType, byte[] content, String sha256,
            UUID actor) {
        return jdbc.sql("""
                        insert into complaint_document (complaint_id, category, title, file_name, media_type, size_bytes, sha256, content,
                                                        created_by)
                        values (:c, :category, :title, :file, :media, :size, :sha, :content, :actor) returning id""")
                .param("c", complaint).param("category", category).param("title", title).param("file", fileName)
                .param("media", mediaType).param("size", content.length).param("sha", sha256).param("content", content)
                .param("actor", actor).query(UUID.class).single();
    }

    record Content(String fileName, String mediaType, byte[] content) {
    }

    Optional<Content> content(UUID complaint, UUID document) {
        return jdbc.sql("select file_name, media_type, content from complaint_document where id = :id and complaint_id = :c")
                .param("id", document).param("c", complaint)
                .query((rs, n) -> new Content(rs.getString(1), rs.getString(2), rs.getBytes(3))).optional();
    }

    boolean isDecisionCopy(UUID complaint, UUID document) {
        return jdbc.sql("""
                        select exists (select 1 from complaint_document
                                       where id = :id and complaint_id = :c and category = 'DECISION_COPY')""")
                .param("id", document).param("c", complaint).query(Boolean.class).single();
    }

    void addArchiveDecision(UUID complaint, ComplaintRequests.ArchiveDecision d, UUID actor) {
        jdbc.sql("""
                        insert into complaint_archive_decision (complaint_id, reason, decided_on, authority_knew_on, decision_document_id,
                                                                recorded_by)
                        values (:c, :reason, :on, :knew, :document, :actor)""")
                .param("c", complaint).param("reason", d.reason().strip()).param("on", d.decidedOn()).param("knew", d.authorityKnewOn())
                .param("document", d.decisionDocumentId()).param("actor", actor).update();
    }

    Optional<ComplaintRequests.ArchiveView> archive(UUID complaint) {
        return jdbc.sql("""
                        select reason, decided_on, authority_knew_on, decision_document_id from complaint_archive_decision
                        where complaint_id = :c""")
                .param("c", complaint)
                .query((rs, n) -> new ComplaintRequests.ArchiveView(rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getObject(3, LocalDate.class), rs.getObject(4, UUID.class)))
                .optional();
    }

    void addGrievanceDecision(UUID complaint, String decision, String reason, String approver, LocalDate on, UUID actor) {
        jdbc.sql("""
                        insert into complaint_grievance_decision (complaint_id, decision, reason, approver_name, decided_on, recorded_by)
                        values (:c, :decision, :reason, :approver, :on, :actor)""")
                .param("c", complaint).param("decision", decision).param("reason", reason).param("approver", approver).param("on", on)
                .param("actor", actor).update();
    }

    Optional<ComplaintRequests.GrievanceView> grievance(UUID complaint) {
        return jdbc.sql("select decision, reason, approver_name, decided_on from complaint_grievance_decision where complaint_id = :c")
                .param("c", complaint)
                .query((rs, n) -> new ComplaintRequests.GrievanceView(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class)))
                .optional();
    }

    boolean activeCourt(UUID court) {
        return jdbc.sql("select exists (select 1 from court where id = :id and active)").param("id", court).query(Boolean.class).single();
    }

    int saveReferral(UUID complaint, ComplaintRequests.Referral r, UUID actor) {
        String sql = r.version() == null
                ? """
                  insert into complaint_referral_draft (complaint_id, referred_on, court_id, court_case_number, charges, updated_by)
                  values (:c, :on, :court, :number, :charges, :actor) on conflict (complaint_id) do nothing"""
                : """
                  update complaint_referral_draft set referred_on = :on, court_id = :court, court_case_number = :number,
                         charges = :charges, version = version + 1, updated_at = now(), updated_by = :actor
                  where complaint_id = :c and version = :version""";
        var spec = jdbc.sql(sql).param("c", complaint).param("on", r.referredOn()).param("court", r.courtId())
                .param("number", blankToNull(r.courtCaseNumber())).param("charges", blankToNull(r.charges())).param("actor", actor);
        return r.version() == null ? spec.update() : spec.param("version", r.version()).update();
    }

    private Optional<ComplaintRequests.ReferralView> referral(UUID complaint) {
        return jdbc.sql("""
                        select r.*, c.name_ar, c.name_en from complaint_referral_draft r left join court c on c.id = r.court_id
                        where r.complaint_id = :c""")
                .param("c", complaint)
                .query((rs, n) -> {
                    LocalDate on = rs.getObject("referred_on", LocalDate.class);
                    UUID court = rs.getObject("court_id", UUID.class);
                    String number = rs.getString("court_case_number");
                    String charges = rs.getString("charges");
                    // Program document: the referral records its date, the court, the case number and the charges.
                    List<String> missing = new ArrayList<>();
                    if (on == null) {
                        missing.add("referredOn");
                    }
                    if (court == null) {
                        missing.add("courtId");
                    }
                    if (number == null) {
                        missing.add("courtCaseNumber");
                    }
                    if (charges == null) {
                        missing.add("charges");
                    }
                    return new ComplaintRequests.ReferralView(on, court, rs.getString("name_ar"), rs.getString("name_en"), number,
                            charges, rs.getLong("version"), missing);
                })
                .optional();
    }

    ComplaintRequests.Detail detail(UUID id) {
        record Head(ComplaintRequests.Summary summary, String incident, LocalDate incidentOn, String qualification, long version) {
        }
        Head head = jdbc.sql(SUMMARY + " where c.id = :id").param("id", id)
                .query((rs, n) -> new Head(summary(rs), rs.getString("incident_summary"), rs.getObject("incident_on", LocalDate.class),
                        rs.getString("legal_qualification"), rs.getLong("version")))
                .single();
        List<ComplaintRequests.RespondentView> respondents = jdbc
                .sql("select * from complaint_respondent where complaint_id = :c order by created_at, name, id").param("c", id)
                .query((rs, n) -> new ComplaintRequests.RespondentView(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("kind"), rs.getString("identifier"), rs.getString("removed_reason")))
                .list();
        List<ComplaintRequests.PersonView> access = jdbc.sql("""
                        select a.user_id, u.display_name from complaint_access a join app_user u on u.id = a.user_id
                        where a.complaint_id = :c and a.revoked_at is null order by u.display_name""")
                .param("c", id)
                .query((rs, n) -> new ComplaintRequests.PersonView(rs.getObject(1, UUID.class), rs.getString(2))).list();
        List<ComplaintRequests.HistoryView> history = jdbc.sql("""
                        select h.from_status, h.to_status, h.changed_at, u.display_name from complaint_status_history h
                        left join app_user u on u.id = h.changed_by where h.complaint_id = :c order by h.id""")
                .param("c", id)
                .query((rs, n) -> new ComplaintRequests.HistoryView(rs.getString(1), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getString(4)))
                .list();
        List<ComplaintRequests.SessionView> sessions = jdbc
                .sql("select * from complaint_session where complaint_id = :c order by held_on, created_at").param("c", id)
                .query((rs, n) -> new ComplaintRequests.SessionView(rs.getObject("id", UUID.class),
                        rs.getObject("held_on", LocalDate.class), rs.getString("attendees"), rs.getString("proceedings"),
                        rs.getObject("next_on", LocalDate.class), rs.getString("required_before")))
                .list();
        List<ComplaintRequests.RequestView> requests = jdbc
                .sql("select * from complaint_request where complaint_id = :c order by requested_on, created_at").param("c", id)
                .query((rs, n) -> new ComplaintRequests.RequestView(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getString("description"), rs.getObject("requested_on", LocalDate.class),
                        rs.getObject("responded_on", LocalDate.class), rs.getString("response_note"), rs.getLong("version")))
                .list();
        List<ComplaintRequests.DocumentView> documents = jdbc.sql("""
                        select id, category, title, file_name, media_type, size_bytes, created_at from complaint_document
                        where complaint_id = :c order by created_at, id""")
                .param("c", id)
                .query((rs, n) -> new ComplaintRequests.DocumentView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getInt(6), rs.getObject(7, OffsetDateTime.class).toInstant()))
                .list();
        return new ComplaintRequests.Detail(head.summary(), head.incident(), head.incidentOn(), head.qualification(), head.version(),
                respondents, access, history, sessions, requests, documents, archive(id).orElse(null), grievance(id).orElse(null),
                referral(id).orElse(null));
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
