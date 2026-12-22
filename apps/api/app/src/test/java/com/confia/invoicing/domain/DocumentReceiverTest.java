package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The receiver of a document carries a personal datum and a fiscal one: neither reaches a log through {@code toString}. */
class DocumentReceiverTest {

    @Test
    void toStringShowsNeitherTheRtnNorTheName() {
        DocumentReceiver receiver = new DocumentReceiver("Maria Perez", "08011999123456");

        assertThat(receiver.toString()).doesNotContain("08011999123456").doesNotContain("Maria").doesNotContain("Perez");
        assertThat(new DocumentReceiver("Maria Perez", null).toString()).doesNotContain("Maria");
    }

    @Test
    void equalityAndAccessorsStillUseTheValues() {
        assertThat(new DocumentReceiver("Maria Perez", "123")).isEqualTo(new DocumentReceiver("Maria Perez", "123"));
        assertThat(new DocumentReceiver("Maria Perez", "123").rtn()).isEqualTo("123");
    }
}
