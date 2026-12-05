package io.github.gurmilansdev.bankingsim.platform.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Unit test: the events reach a Logback list appender, so the assertions do not depend on the
 * output format. The two filters run in the same order as in the application.
 */
class RequestLoggingFilterTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private Level previousLevel;

    @BeforeEach
    void captureTheEvents() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void stopCapturing() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }

    @Test
    void logsOneLineWithTheRequestIdentifierAndNoSensitiveData() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        request.setQueryString("password=secret-in-query");
        request.addHeader("X-Request-Id", "logged-request");
        request.addHeader("Authorization", "Bearer secret-token");
        request.addHeader("Cookie", "session=secret-cookie");
        request.setContent("{\"password\":\"secret-in-body\"}".getBytes(StandardCharsets.UTF_8));

        serve(request, (req, res) -> ((HttpServletResponse) res).setStatus(201));

        ILoggingEvent line = theOnlyLine();
        assertThat(line.getLevel()).isEqualTo(Level.INFO);
        assertThat(line.getFormattedMessage()).matches("POST /api/v1/transfers -> 201 \\(\\d+ ms\\)");
        assertThat(line.getMDCPropertyMap()).containsEntry("requestId", "logged-request");
        assertThat(pairs(line)).containsEntry("httpMethod", "POST")
                .containsEntry("path", "/api/v1/transfers")
                .containsEntry("status", 201)
                .containsKey("durationMs");
        assertThat(line.getFormattedMessage() + pairs(line)).doesNotContain("secret");
    }

    @Test
    void logsTheStatusOfAnErrorResponse() throws Exception {
        serve(new MockHttpServletRequest("GET", "/missing"), (req, res) -> ((HttpServletResponse) res).sendError(404));

        assertThat(pairs(theOnlyLine())).containsEntry("status", 404);
    }

    @Test
    void logsA500AndTheErrorTypeWhenTheChainThrows() {
        FilterChain failing = (req, res) -> {
            throw new IllegalStateException("not logged: may contain data");
        };

        assertThatThrownBy(() -> serve(new MockHttpServletRequest("GET", "/boom"), failing))
                .isInstanceOf(IllegalStateException.class);

        ILoggingEvent line = theOnlyLine();
        assertThat(pairs(line)).containsEntry("status", 500)
                .containsEntry("errorType", IllegalStateException.class.getName());
        assertThat(line.getFormattedMessage()).doesNotContain("not logged");
    }

    private static void serve(MockHttpServletRequest request, FilterChain application) throws Exception {
        RequestIdFilter requestId = new RequestIdFilter();
        RequestLoggingFilter logging = new RequestLoggingFilter();
        requestId.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> logging.doFilter(req, res, application));
    }

    private ILoggingEvent theOnlyLine() {
        assertThat(appender.list).hasSize(1);
        return appender.list.getFirst();
    }

    private static Map<String, Object> pairs(ILoggingEvent event) {
        return event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }
}
