package com.yggdrasil.web.controller;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class DocController {
    @GetMapping("/")
    public String root() {
        return "forward:/documents.html";
    }

    @GetMapping("/doc/{docId}")
    public String doc(@PathVariable String docId) {
        return "forward:/index.html";
    }
}