package com.lawdesk.complaints;

import java.util.List;
import java.util.Map;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/** Upload failures of the complaint documents as problems, never a 500. */
@RestControllerAdvice(assignableTypes = ComplaintController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ComplaintRequestErrors {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail tooLarge(MaxUploadSizeExceededException e) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setProperty("errors", List.of(Map.of("field", "file", "code", "MaxSize")));
        return problem;
    }

    @ExceptionHandler(MultipartException.class)
    ProblemDetail unreadable(MultipartException e) {
        return ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
    }
}
