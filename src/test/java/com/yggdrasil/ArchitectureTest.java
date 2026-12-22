package com.yggdrasil;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Enforces top-level architectural layering boundaries across {@code com.yggdrasil.*}.
 * Package cycle checks are intentionally omitted per current repository direction.
 */
@AnalyzeClasses(packages = "com.yggdrasil", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureTest {

    @ArchTest
    static final ArchRule web_and_mcp_must_not_access_persistence_directly =
            noClasses().that().resideInAnyPackage("..web..", "..mcp..")
                    .should().dependOnClassesThat().resideInAPackage("..document.persistence..");

    @ArchTest
    static final ArchRule domain_core_must_stay_isolated_from_transport_and_persistence =
            noClasses().that().resideInAnyPackage(
                            "..document.engine..",
                            "..document.template..",
                            "..document.hierarchy..",
                            "..document.validation..",
                            "..document.model.."
                    )
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "..mcp..",
                            "..websocket..",
                            "..web..",
                            "..document.persistence.."
                    );

    @ArchTest
    static final ArchRule error_packages_must_not_depend_on_upper_layers =
            noClasses().that().resideInAPackage("com.yggdrasil.error..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "..document..",
                            "..mcp..",
                            "..websocket..",
                            "..web.."
                    );

    @ArchTest
    static final ArchRule persistence_must_not_depend_on_transport_layers =
            noClasses().that().resideInAPackage("..document.persistence..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "..mcp..",
                            "..websocket..",
                            "..web.."
                    );
}
