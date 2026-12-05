package io.github.gurmilansdev.bankingsim.platform.web.internal;

import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The error page of the servlet container ({@code /error}), in the API error format instead of
 * Spring Boot's default body. It renders what never reached {@link ProblemDetailsHandler}: errors
 * the container handles itself, such as an exception thrown by a filter.
 *
 * <p>It runs in the ERROR dispatch, where {@link RequestIdFilter} has restored the identifier of
 * the request. Requested directly, outside an ERROR dispatch, it is rejected by security.
 */
@RestController
class ProblemErrorController implements ErrorController {

    private final ProblemDetails problems;

    ProblemErrorController(ProblemDetails problems) {
        this.problems = problems;
    }

    @RequestMapping("${server.error.path:/error}")
    ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        ErrorCode code = ErrorCode.forStatus((status instanceof Integer value) ? value : 500);
        return ResponseEntity.status(code.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problems.create(code, null, request));
    }
}
