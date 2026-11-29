package com.lawdesk.complaints;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.lawdesk.api.BusinessRuleException;
import com.lawdesk.api.ConflictException;
import com.lawdesk.api.FieldErrorException;
import com.lawdesk.api.NotFoundException;
import com.lawdesk.api.PageResponse;
import com.lawdesk.audit.AuditLog;
import com.lawdesk.documents.UploadedFileTypes;
import com.lawdesk.security.ActorRef;
import com.lawdesk.security.CurrentActor;
import com.lawdesk.users.UserDirectory;

/**
 * Prosecution complaints (LD-064). Only members of the legal department reach them, and of those only the ones the complaint
 * is visible to; a complaint a user may not see is reported as missing. Every change is audited and every status change is
 * kept with who made it and when. Nothing here calculates a grievance period or opens a case.
 */
@Service
class ComplaintService {

    static final String CLOSED = "COMPLAINT_CLOSED";
    static final String NOT_IN_INVESTIGATION = "COMPLAINT_NOT_IN_INVESTIGATION";
    static final String NOT_ARCHIVED = "COMPLAINT_NOT_ARCHIVED";
    static final String CANNOT_CLOSE = "COMPLAINT_CANNOT_CLOSE_YET";
    static final String DATE_ORDER = "COMPLAINT_DATE_ORDER";
    static final String NOT_A_LEGAL_MEMBER = "COMPLAINT_NOT_A_LEGAL_MEMBER";
    static final String DECISION_COPY_REQUIRED = "COMPLAINT_DECISION_COPY_REQUIRED";
    static final String DETAILS_REQUIRED = "COMPLAINT_DECISION_DETAILS_REQUIRED";

    private static final int MAX_BYTES = 10 * 1024 * 1024;

    private final ComplaintRepository store;
    private final UserDirectory users;
    private final CurrentActor currentActor;
    private final AuditLog audit;

    ComplaintService(ComplaintRepository store, UserDirectory users, CurrentActor currentActor, AuditLog audit) {
        this.store = store;
        this.users = users;
        this.currentActor = currentActor;
        this.audit = audit;
    }

    private ActorRef member() {
        ActorRef actor = currentActor.require();
        if (!users.isLegalDepartmentMember(actor.id())) {
            throw new AccessDeniedException("complaints are for members of the legal department");
        }
        return actor;
    }

    private ActorRef seeing(UUID id) {
        ActorRef actor = member();
        if (!store.visible(id, actor.id())) {
            throw new NotFoundException("complaint");
        }
        return actor;
    }

    /** The locked row of a complaint the actor sees; a closed complaint takes no further change. */
    private ComplaintRepository.Row changing(UUID id) {
        ComplaintRepository.Row row = store.lock(id).orElseThrow(() -> new NotFoundException("complaint"));
        if ("CLOSED".equals(row.status())) {
            throw rule(CLOSED, "a closed complaint is not changed");
        }
        return row;
    }

    @Transactional(readOnly = true)
    PageResponse<ComplaintRequests.Summary> list(String status, int page, int size) {
        ActorRef actor = member();
        var items = store.list(actor.id(), status, size, (long) page * size);
        long total = store.count(actor.id(), status);
        return new PageResponse<>(items, page, size, total, (int) Math.ceil((double) total / size));
    }

    @Transactional(readOnly = true)
    ComplaintRequests.Detail get(UUID id) {
        seeing(id);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail create(ComplaintRequests.Complaint request) {
        ActorRef actor = member();
        check(request);
        if (request.respondents() == null || request.respondents().isEmpty()) {
            throw new FieldErrorException("respondents", "NotEmpty");
        }
        UUID id = store.insert(request, actor.id());
        request.respondents().forEach(r -> store.addRespondent(id, r, actor.id()));
        store.history(id, null, "SUBMITTED", actor.id());
        audit(actor, "COMPLAINT_CREATE", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail update(UUID id, ComplaintRequests.Complaint request) {
        ActorRef actor = seeing(id);
        changing(id);
        check(request);
        if (request.version() == null || store.update(id, request, actor.id()) == 0) {
            throw new ConflictException("the complaint was changed by someone else");
        }
        audit(actor, "COMPLAINT_UPDATE", id, null);
        return visibleDetail(id, actor);
    }

    /** A researcher who hands the complaint to someone else may no longer see it; then only its number is answered. */
    private ComplaintRequests.Detail visibleDetail(UUID id, ActorRef actor) {
        if (!store.visible(id, actor.id())) {
            throw new NotFoundException("complaint");
        }
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail addRespondent(UUID id, ComplaintRequests.Respondent request) {
        ActorRef actor = seeing(id);
        changing(id);
        store.addRespondent(id, request, actor.id());
        audit(actor, "COMPLAINT_RESPONDENT_ADD", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail removeRespondent(UUID id, UUID respondent, String reason) {
        ActorRef actor = seeing(id);
        changing(id);
        if (store.removeRespondent(id, respondent, reason.strip()) == 0) {
            throw new NotFoundException("respondent");
        }
        audit(actor, "COMPLAINT_RESPONDENT_REMOVE", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail grant(UUID id, UUID user) {
        ActorRef actor = seeing(id);
        changing(id);
        requireLegalMember(user);
        store.grant(id, user, actor.id());
        audit(actor, "COMPLAINT_ACCESS_GRANT", id, user.toString());
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail revoke(UUID id, UUID user) {
        ActorRef actor = seeing(id);
        changing(id);
        if (store.revoke(id, user, actor.id()) == 0) {
            throw new NotFoundException("access");
        }
        audit(actor, "COMPLAINT_ACCESS_REVOKE", id, user.toString());
        return visibleDetail(id, actor);
    }

    @Transactional
    ComplaintRequests.Detail addSession(UUID id, ComplaintRequests.Session request) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = investigating(id);
        notBefore(request.heldOn(), row.submittedOn(), "heldOn");
        if (request.nextOn() != null && !request.nextOn().isAfter(request.heldOn())) {
            throw rule(DATE_ORDER, "the next session follows this one");
        }
        store.addSession(id, request, actor.id());
        startInvestigation(row, actor);
        audit(actor, "COMPLAINT_SESSION_ADD", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail addRequest(UUID id, ComplaintRequests.ProsecutionRequest request) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = investigating(id);
        notBefore(request.requestedOn(), row.submittedOn(), "requestedOn");
        store.addRequest(id, request, actor.id());
        startInvestigation(row, actor);
        audit(actor, "COMPLAINT_REQUEST_ADD", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail respond(UUID id, UUID request, ComplaintRequests.Response response) {
        ActorRef actor = seeing(id);
        changing(id);
        LocalDate asked = store.requestedOn(id, request).orElseThrow(() -> new NotFoundException("request"));
        notBefore(response.respondedOn(), asked, "respondedOn");
        if (store.respond(request, response) == 0) {
            throw new ConflictException("the request was changed by someone else");
        }
        audit(actor, "COMPLAINT_REQUEST_RESPOND", id, null);
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail addDocument(UUID id, ComplaintRequests.DocumentCategory category, MultipartFile file, String title) {
        ActorRef actor = seeing(id);
        changing(id);
        if (file == null || file.isEmpty()) {
            throw new FieldErrorException("file", "NotNull");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new FieldErrorException("file", "MaxSize");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new FieldErrorException("file", "Unreadable");
        }
        String mediaType = UploadedFileTypes.mediaTypeOf(content).orElseThrow(() -> new FieldErrorException("file", "Format"));
        String fileName = fileName(file.getOriginalFilename());
        String name = ComplaintRepository.blankToNull(title) == null ? fileName : title.strip();
        UUID document = store.addDocument(id, category.name(), cut(name, 200), fileName, mediaType, content, sha256(content), actor.id());
        audit(actor, "COMPLAINT_DOCUMENT_ADD", id, document.toString());
        return store.detail(id);
    }

    @Transactional
    ComplaintRepository.Content download(UUID id, UUID document) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Content content = store.content(id, document).orElseThrow(() -> new NotFoundException("document"));
        audit(actor, "COMPLAINT_DOCUMENT_DOWNLOAD", id, document.toString());
        return content;
    }

    @Transactional
    ComplaintRequests.Detail archive(UUID id, ComplaintRequests.ArchiveDecision request) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = changing(id);
        if (!"UNDER_INVESTIGATION".equals(row.status())) {
            throw rule(NOT_IN_INVESTIGATION, "a preservation decision follows the investigation");
        }
        notBefore(request.decidedOn(), row.submittedOn(), "decidedOn");
        notBefore(request.authorityKnewOn(), request.decidedOn(), "authorityKnewOn");
        if (!store.isDecisionCopy(id, request.decisionDocumentId())) {
            throw rule(DECISION_COPY_REQUIRED, "attach the copy of the decision first");
        }
        store.addArchiveDecision(id, request, actor.id());
        store.setStatus(id, row.status(), "ARCHIVED", actor.id());
        audit(actor, "COMPLAINT_STATUS_CHANGE", id, row.status() + " -> ARCHIVED");
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail grievance(UUID id, ComplaintRequests.GrievanceDecision request) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = changing(id);
        ComplaintRequests.ArchiveView archive = store.archive(id)
                .orElseThrow(() -> rule(NOT_ARCHIVED, "there is no preservation decision"));
        if (store.grievance(id).isPresent()) {
            throw new ConflictException("the grievance decision is already recorded");
        }
        notBefore(request.decidedOn(), archive.decidedOn(), "decidedOn");
        String reason = ComplaintRepository.blankToNull(request.reason());
        String approver = ComplaintRepository.blankToNull(request.approverName());
        if (request.decision() == ComplaintRequests.Grievance.NO_GRIEVANCE && (reason == null || approver == null)) {
            throw rule(DETAILS_REQUIRED, "a decision not to file a grievance needs its reason and approver");
        }
        store.addGrievanceDecision(row.id(), request.decision().name(), reason, approver, request.decidedOn(), actor.id());
        audit(actor, "COMPLAINT_GRIEVANCE_DECIDE", id, request.decision().name());
        return store.detail(id);
    }

    /**
     * Closure is an explicit action. It follows a recorded decision not to file a grievance; a filed grievance keeps the
     * complaint open, and closing after the grievance period elapses waits for an approved period.
     */
    @Transactional
    ComplaintRequests.Detail close(UUID id, long version) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = changing(id);
        if (row.version() != version) {
            throw new ConflictException("the complaint was changed by someone else");
        }
        if (!"ARCHIVED".equals(row.status())
                || store.grievance(id).filter(g -> "NO_GRIEVANCE".equals(g.decision())).isEmpty()) {
            throw rule(CANNOT_CLOSE, "closure follows a recorded decision not to file a grievance");
        }
        store.setStatus(id, row.status(), "CLOSED", actor.id());
        audit(actor, "COMPLAINT_STATUS_CHANGE", id, row.status() + " -> CLOSED");
        return store.detail(id);
    }

    @Transactional
    ComplaintRequests.Detail referral(UUID id, ComplaintRequests.Referral request) {
        ActorRef actor = seeing(id);
        ComplaintRepository.Row row = changing(id);
        if (!"UNDER_INVESTIGATION".equals(row.status())) {
            throw rule(NOT_IN_INVESTIGATION, "a referral follows the investigation");
        }
        if (request.referredOn() != null) {
            notBefore(request.referredOn(), row.submittedOn(), "referredOn");
        }
        if (request.courtId() != null && !store.activeCourt(request.courtId())) {
            throw new FieldErrorException("courtId", "Unknown");
        }
        if (store.saveReferral(id, request, actor.id()) == 0) {
            throw new ConflictException("the referral draft was changed by someone else");
        }
        audit(actor, "COMPLAINT_REFERRAL_DRAFT", id, null);
        return store.detail(id);
    }

    private ComplaintRepository.Row investigating(UUID id) {
        ComplaintRepository.Row row = changing(id);
        if (!"SUBMITTED".equals(row.status()) && !"UNDER_INVESTIGATION".equals(row.status())) {
            throw rule(NOT_IN_INVESTIGATION, "the investigation is over");
        }
        return row;
    }

    /** Program document stage 2: once a session or a request is recorded the complaint is under investigation. */
    private void startInvestigation(ComplaintRepository.Row row, ActorRef actor) {
        if ("SUBMITTED".equals(row.status())) {
            store.setStatus(row.id(), "SUBMITTED", "UNDER_INVESTIGATION", actor.id());
            audit(actor, "COMPLAINT_STATUS_CHANGE", row.id(), "SUBMITTED -> UNDER_INVESTIGATION");
        }
    }

    private void check(ComplaintRequests.Complaint request) {
        notBefore(request.submittedOn(), request.incidentOn(), "submittedOn");
        requireLegalMember(request.researcherId());
    }

    private void requireLegalMember(UUID user) {
        if (!users.isLegalDepartmentMember(user)) {
            throw rule(NOT_A_LEGAL_MEMBER, "the person is not an active member of the legal department");
        }
    }

    private static void notBefore(LocalDate date, LocalDate earliest, String field) {
        if (date.isBefore(earliest)) {
            throw new BusinessRuleException(DATE_ORDER, field + " is earlier than " + earliest);
        }
    }

    private static BusinessRuleException rule(String code, String message) {
        return new BusinessRuleException(code, message);
    }

    private void audit(ActorRef actor, String action, UUID complaint, String detail) {
        audit.recordWithChange(action, actor.id(), actor.username(), "COMPLAINT", complaint.toString(), detail);
    }

    private static String fileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
        return name.isEmpty() ? "document" : cut(name, 255);
    }

    private static String cut(String value, int length) {
        return value.length() <= length ? value : value.substring(0, length);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
