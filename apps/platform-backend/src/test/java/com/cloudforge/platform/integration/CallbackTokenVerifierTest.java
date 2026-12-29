package com.cloudforge.platform.integration;

import com.cloudforge.platform.common.InvalidCallbackTokenException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallbackTokenVerifierTest {

    private final CallbackTokenVerifier verifier = new CallbackTokenVerifier(
        new CallbackProperties("secret-callback-token", "http://localhost:8090")
    );

    @Test
    void verify_acceptsExactMatchingToken() {
        assertThatCode(() -> verifier.verify("secret-callback-token"))
            .doesNotThrowAnyException();
    }

    @Test
    void verify_rejectsInvalidOrBlankTokens() {
        assertThatThrownBy(() -> verifier.verify("wrong-token"))
            .isInstanceOf(InvalidCallbackTokenException.class);

        assertThatThrownBy(() -> verifier.verify("   "))
            .isInstanceOf(InvalidCallbackTokenException.class);

        assertThatThrownBy(() -> verifier.verify(null))
            .isInstanceOf(InvalidCallbackTokenException.class);
    }
}
