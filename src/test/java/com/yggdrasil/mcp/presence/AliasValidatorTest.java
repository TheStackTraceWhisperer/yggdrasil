package com.yggdrasil.mcp.presence;

import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AliasValidatorTest {

    @Test
    void validatesTrimsAndResetsAliases() {
        assertThat(AliasValidator.validateAndNormalize(null)).isNull();
        assertThat(AliasValidator.validateAndNormalize("")).isNull();
        assertThat(AliasValidator.validateAndNormalize("   \t  ")).isNull();
        assertThat(AliasValidator.validateAndNormalize("  claude-triage  ")).isEqualTo("claude-triage");
        assertThat(AliasValidator.validateAndNormalize("a".repeat(24))).hasSize(24);
        assertThat(AliasValidator.validateAndNormalize("🚀".repeat(24))).isEqualTo("🚀".repeat(24));
    }

    @Test
    void rejectsOversizedOrControlCharacterAliases() {
        assertThatThrownBy(() -> AliasValidator.validateAndNormalize("a".repeat(25)))
                .isInstanceOf(DocServiceException.class)
                .satisfies(ex -> {
                    DocServiceException dse = (DocServiceException) ex;
                    assertThat(dse.getCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT);
                    assertThat(dse.isRetryable()).isFalse();
                });

        assertThatThrownBy(() -> AliasValidator.validateAndNormalize("bad\nalias"))
                .isInstanceOf(DocServiceException.class)
                .extracting(ex -> ((DocServiceException) ex).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        assertThatThrownBy(() -> AliasValidator.validateAndNormalize("bad\u200Balias"))
                .isInstanceOf(DocServiceException.class)
                .extracting(ex -> ((DocServiceException) ex).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
    }

    @Test
    void formatsAuditActorSafely() {
        assertThat(AliasValidator.toMcpAuditActor("  claude triage  ")).isEqualTo("mcp:claude_triage");
        assertThat(AliasValidator.toMcpAuditActor("   ")).isEqualTo("mcp:unknown");
    }
}
