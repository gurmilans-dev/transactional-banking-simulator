package com.flowbank.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The masking rule of DI-33: first word, initial of the last word, full stop; never more than that. */
class HolderNameMaskingTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Mario Rossi            | Mario R.",
            "Maria Grazia De Luca   | Maria L.",
            "Anna Maria Bianchi     | Anna B.",
            "'   Mario    Rossi  '  | Mario R.",
            "'Mario\tRossi'         | Mario R.",
            "mario rossi            | mario r.",
    })
    void showsTheFirstWordAndTheInitialOfTheLast(String fullName, String masked) {
        assertThat(HolderNameMasking.masked(fullName)).isEqualTo(masked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // a no-break space separates words too
            "'Mario Rossi'                 | Mario R.",
            // Émile written as E + combining accent: one initial, not a bare "E"
            "'Jean Émile'                 | Jean É.",
            "'Zoë Ørsted'                       | Zoë Ø.",
            "'Ἀλέξανδρος Παπαδόπουλος'          | Ἀλέξανδρος Π.",
            "'李 小龍'                           | 李 小.",
            // a character outside the BMP (a surrogate pair) is kept whole
            "'Ada 𝓛ovelace'                     | Ada 𝓛.",
    })
    void handlesUnicodeAsAReaderSeesIt(String fullName, String masked) {
        assertThat(HolderNameMasking.masked(fullName)).isEqualTo(masked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Cher           | C.",
            "'   Cher   '   | C.",
            "Ørsted         | Ø.",
    })
    void aSingleWordGivesOnlyItsInitialSoAFullNameIsNeverShown(String fullName, String masked) {
        assertThat(HolderNameMasking.masked(fullName)).isEqualTo(masked);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "\t\n", "  ", "‮", "​" })
    void aNameWithoutVisibleCharactersIsNeverGuessed(String fullName) {
        assertThat(HolderNameMasking.masked(fullName)).isEqualTo("***");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // a right-to-left override would make the name read differently on screen
            "'Mario ‮Rossi'  | Mario R.",
            "'Ma​rio Rossi'  | Mario R.",
    })
    void invisibleFormatCharactersAreRemovedFromMaskedNames(String fullName, String masked) {
        assertThat(HolderNameMasking.masked(fullName)).isEqualTo(masked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Mario Rossi                 | Mario Rossi",
            "'  Maria   Grazia De Luca ' | Maria Grazia De Luca",
            "Cher                        | Cher",
    })
    void theHolderSeesTheirFullNameWithNormalisedSpaces(String fullName, String full) {
        assertThat(HolderNameMasking.full(fullName)).isEqualTo(full);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   " })
    void aMissingFullNameIsNeverInvented(String fullName) {
        assertThat(HolderNameMasking.full(fullName)).isEqualTo("***");
    }
}
