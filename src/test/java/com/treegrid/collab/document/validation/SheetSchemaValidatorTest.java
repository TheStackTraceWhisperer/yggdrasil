package com.treegrid.collab.document.validation;

import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.DocServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SheetSchemaValidatorTest {
    private final SheetSchemaValidator validator = new SheetSchemaValidator();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validatesAllSchemaTypesMatchingUiSemantics() throws Exception {
        // Freeform and empty always valid
        assertThat(validator.validateCellValue("anything", mapper.readTree("{\"type\":\"freeform\"}"))).isEmpty();
        assertThat(validator.validateCellValue("", mapper.readTree("{\"type\":\"number\",\"minNum\":\"1\"}"))).isEmpty();
        assertThat(validator.validateCellValue("   ", mapper.readTree("{\"type\":\"enum\",\"enumOptions\":[\"A\"]}"))).isEmpty();

        // Number schema
        var numSchema = mapper.readTree("{\"type\":\"number\",\"integerOnly\":true,\"minNum\":\"1\",\"maxNum\":\"13\"}");
        assertThat(validator.validateCellValue("5", numSchema)).isEmpty();
        assertThat(validator.validateCellValue("abc", numSchema)).isPresent();
        assertThat(validator.validateCellValue("3.5", numSchema)).isPresent();
        assertThat(validator.validateCellValue("0", numSchema)).isPresent();
        assertThat(validator.validateCellValue("21", numSchema)).isPresent();

        // Enum schema
        var enumSchema = mapper.readTree("{\"type\":\"enum\",\"enumOptions\":[\"P0\",\"P1\",\"P2\"]}");
        assertThat(validator.validateCellValue("P1", enumSchema)).isEmpty();
        assertThat(validator.validateCellValue("p1", enumSchema)).isPresent();

        // Date schema with strict calendar validation
        var dateSchema = mapper.readTree("{\"type\":\"date\",\"minDate\":\"2026-01-01\",\"maxDate\":\"2026-12-31\"}");
        assertThat(validator.validateCellValue("2026-06-15", dateSchema)).isEmpty();
        assertThat(validator.validateCellValue("2026-02-30", dateSchema)).isPresent();
        assertThat(validator.validateCellValue("2025-12-31", dateSchema)).isPresent();
        assertThat(validator.validateCellValue("2027-01-01", dateSchema)).isPresent();

        // Boolean schema
        var boolSchema = mapper.readTree("{\"type\":\"boolean\"}");
        for (String ok : List.of("true", "FALSE", "Yes", "no", "1", "0")) {
            assertThat(validator.validateCellValue(ok, boolSchema)).isEmpty();
        }
        assertThat(validator.validateCellValue("maybe", boolSchema)).isPresent();
    }

    @Test
    void validateAndNormalizeSchemaRejectsInvalidBoundsAndDeduplicatesEnums() throws Exception {
        ObjectNode normalizedEnum = validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"enum\",\"enumOptions\":[\" P0 \",\"P1\",\"P0\",\"  \"]}"),
                mapper
        );
        assertThat(normalizedEnum.path("enumOptions")).hasSize(2);
        assertThat(normalizedEnum.path("enumOptions").get(0).asText()).isEqualTo("P0");
        assertThat(normalizedEnum.path("enumOptions").get(1).asText()).isEqualTo("P1");

        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"enum\",\"enumOptions\":[\"   \",\"\"]}"), mapper))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"number\",\"minNum\":\"10\",\"maxNum\":\"5\"}"), mapper))
                .isInstanceOf(DocServiceException.class);

        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"date\",\"minDate\":\"2026-12-31\",\"maxDate\":\"2026-01-01\"}"), mapper))
                .isInstanceOf(DocServiceException.class);

        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"date\",\"minDate\":\"2026-02-30\"}"), mapper))
                .isInstanceOf(DocServiceException.class);

        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(
                mapper.readTree("{\"type\":\"regex\"}"), mapper))
                .isInstanceOf(DocServiceException.class);
    }

    @Test
    void normalizeCellValueHandlesScalarsNullAndRejectsContainers() {
        assertThat(validator.normalizeCellValue(null)).isEqualTo("");
        assertThat(validator.normalizeCellValue("hello")).isEqualTo("hello");
        assertThat(validator.normalizeCellValue(42)).isEqualTo("42");
        assertThat(validator.normalizeCellValue(true)).isEqualTo("true");
        assertThat(validator.normalizeCellValue(false)).isEqualTo("false");

        assertThatThrownBy(() -> validator.normalizeCellValue(Map.of("a", 1)))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        assertThatThrownBy(() -> validator.normalizeCellValue(List.of("a", "b")))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
    }
}
