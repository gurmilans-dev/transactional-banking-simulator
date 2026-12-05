package io.github.gurmilansdev.bankingsim.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The error codes are a contract with the clients: the enum and the catalog of the API
 * specification (§7.1) must list the same codes with the same statuses.
 */
class ErrorCodeTest {

    // Relative to backend/, the working directory of Surefire.
    private static final Path SPECIFICATION = Path.of("../docs/API_SPECIFICATION.md");

    private static final Pattern CATALOG_ROW = Pattern.compile("^\\| `([A-Z_]+)` \\| (\\d{3}) \\|");

    @Test
    void theEnumIsTheCatalogOfTheApiSpecification() throws IOException {
        Map<String, Integer> enumCodes = Arrays.stream(ErrorCode.values())
                .collect(Collectors.toMap(Enum::name, ErrorCode::status, (a, b) -> a, LinkedHashMap::new));

        assertThat(enumCodes).isEqualTo(catalogOfTheSpecification());
    }

    @Test
    void everyCodeHasAStableTypeAndATitle() {
        assertThat(ErrorCode.INSUFFICIENT_FUNDS.type()).hasToString("urn:bankingsim:problem:insufficient-funds");
        assertThat(ErrorCode.values()).allSatisfy(code -> assertThat(code.title()).isNotBlank());
    }

    @ParameterizedTest
    @CsvSource({ "400, MALFORMED_REQUEST", "401, UNAUTHENTICATED", "403, ACCESS_DENIED", "404, RESOURCE_NOT_FOUND",
            "405, METHOD_NOT_ALLOWED", "406, MALFORMED_REQUEST", "413, PAYLOAD_TOO_LARGE", "415, MALFORMED_REQUEST", "429, RATE_LIMITED",
            "500, INTERNAL_ERROR", "502, INTERNAL_ERROR", "503, SERVICE_UNAVAILABLE" })
    void aStatusWithoutASpecificCodeGetsTheGenericOneOfItsClass(int status, ErrorCode expected) {
        assertThat(ErrorCode.forStatus(status)).isEqualTo(expected);
    }

    private static Map<String, Integer> catalogOfTheSpecification() throws IOException {
        List<String> lines = Files.readAllLines(SPECIFICATION);
        int start = lines.indexOf("### 7.1 Error code catalogue");
        assertThat(start).as("section 7.1 in %s", SPECIFICATION).isNotNegative();
        Map<String, Integer> catalog = new LinkedHashMap<>();
        for (String line : lines.subList(start + 1, lines.size())) {
            if (line.startsWith("## ")) {
                break;
            }
            Matcher row = CATALOG_ROW.matcher(line);
            if (row.find()) {
                catalog.put(row.group(1), Integer.valueOf(row.group(2)));
            }
        }
        return catalog;
    }
}
