package io.github.gurmilansdev.bankingsim.platform.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Unit test: every request runs on the test thread, like consecutive requests on a pooled thread. */
class RequestIdFilterTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void clearTheTestThread() {
        MDC.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = { "a", "abc-123", "0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a11", "A.b_c-9" })
    void keepsAValidIdentifier(String value) throws Exception {
        assertThat(run(requestWithHeader(value)).requestId()).isEqualTo(value);
    }

    @Test
    void acceptsSixtyFourCharacters() throws Exception {
        String longest = "a".repeat(64);

        assertThat(run(requestWithHeader(longest)).requestId()).isEqualTo(longest);
    }

    @Test
    void generatesAnIdentifierWhenTheHeaderIsMissing() throws Exception {
        assertThat(run(new MockHttpServletRequest("GET", "/")).requestId()).matches(UUID_PATTERN);
    }

    static Stream<Arguments> invalidIdentifiers() {
        return Stream.of(
                Arguments.of("empty", ""),
                Arguments.of("blank", " "),
                Arguments.of("space", "abc def"),
                Arguments.of("line break (log injection)", "abc\r\n2026-01-01 INFO forged line"),
                Arguments.of("markup", "<script>"),
                Arguments.of("non-ASCII letter", "ü"),
                Arguments.of("slash", "a/b"),
                Arguments.of("semicolon", "a;b"),
                Arguments.of("65 characters", "a".repeat(65)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidIdentifiers")
    void replacesAnInvalidIdentifier(String description, String value) throws Exception {
        Outcome outcome = run(requestWithHeader(value));

        assertThat(outcome.requestId()).matches(UUID_PATTERN).isNotEqualTo(value);
        assertThat(outcome.mdcDuringTheChain()).isEqualTo(outcome.requestId());
    }

    @Test
    void putsTheIdentifierInTheMdcOnlyDuringTheRequest() throws Exception {
        Outcome outcome = run(requestWithHeader("during-the-request"));

        assertThat(outcome.mdcDuringTheChain()).isEqualTo("during-the-request");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void consecutiveRequestsOnTheSameThreadDoNotShareTheIdentifier() throws Exception {
        Outcome first = run(requestWithHeader("first-request"));
        Outcome second = run(new MockHttpServletRequest("GET", "/"));

        assertThat(first.mdcDuringTheChain()).isEqualTo("first-request");
        assertThat(second.mdcDuringTheChain()).matches(UUID_PATTERN);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void restoresAPreviousValueAndLeavesOtherEntriesAlone() throws Exception {
        MDC.put(RequestIdFilter.MDC_KEY, "set-by-someone-else");
        MDC.put("otherKey", "other-value");

        Outcome outcome = run(requestWithHeader("this-request"));

        assertThat(outcome.mdcDuringTheChain()).isEqualTo("this-request");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isEqualTo("set-by-someone-else");
        assertThat(MDC.get("otherKey")).isEqualTo("other-value");
    }

    @Test
    void cleansUpAndKeepsTheHeaderWhenTheChainThrows() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain failing = (request, ignored) -> {
            throw new IllegalStateException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(requestWithHeader("failing-request"), response, failing))
                .isInstanceOf(IllegalStateException.class);
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("failing-request");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void theErrorDispatchKeepsTheIdentifierOfTheRequest() throws Exception {
        // The container renders /error in a second dispatch of the same request object.
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/missing");
        Outcome requestDispatch = run(request);

        request.setDispatcherType(DispatcherType.ERROR);
        Outcome errorDispatch = run(request);

        assertThat(errorDispatch.mdcDuringTheChain()).isEqualTo(requestDispatch.requestId());
        assertThat(errorDispatch.requestId()).isEqualTo(requestDispatch.requestId());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    private static MockHttpServletRequest requestWithHeader(String value) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.addHeader(RequestIdFilter.HEADER, value);
        return request;
    }

    private Outcome run(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> seen.set(MDC.get(RequestIdFilter.MDC_KEY)));
        return new Outcome(response.getHeader(RequestIdFilter.HEADER), seen.get());
    }

    private record Outcome(String requestId, String mdcDuringTheChain) {
    }
}
