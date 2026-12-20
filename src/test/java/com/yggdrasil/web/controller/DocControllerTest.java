package com.yggdrasil.web.controller;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocControllerTest {

    private final DocController controller = new DocController();

    @Test
    void rootForwardsToDocumentsHtml() {
        assertThat(controller.root()).isEqualTo("forward:/documents.html");
    }

    @Test
    void docForwardsToIndexHtml() {
        assertThat(controller.doc("roadmap")).isEqualTo("forward:/index.html");
    }
}
