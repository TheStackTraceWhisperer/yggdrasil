package com.treegrid.collab.web.controller;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocControllerTest {

    private final DocController controller = new DocController();

    @Test
    void rootRedirectsToDefaultDocument() {
        assertThat(controller.root()).isEqualTo("redirect:/doc/default");
    }

    @Test
    void docForwardsToIndexHtml() {
        assertThat(controller.doc("roadmap")).isEqualTo("forward:/index.html");
    }
}
