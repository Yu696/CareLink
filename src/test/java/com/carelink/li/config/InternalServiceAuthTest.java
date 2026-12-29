package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalServiceAuthTest {

    @Test
    void acceptsOnlyExactServiceTokenHeader() {
        InternalServiceAuth auth = new InternalServiceAuth("li-inbound-secret");

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Service-Token", "li-inbound-secret");
        assertThatCode(() -> auth.require(request)).doesNotThrowAnyException();
        assertThatCode(() -> auth.require("li-inbound-secret")).doesNotThrowAnyException();

        for (String candidate : new String[]{null, "", " ", "wrong", "Bearer li-inbound-secret",
                "li-inbound-secret "}) {
            assertThatThrownBy(() -> auth.require(candidate))
                    .isInstanceOf(BizException.class)
                    .satisfies(error -> assertThat(((BizException) error).errorCode())
                            .isEqualTo(ErrorCode.UNAUTHORIZED));
        }
    }

    @Test
    void legacyAuthorizationBearerDoesNotSatisfyInternalAuth() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer li-inbound-secret");

        assertThatThrownBy(() -> new InternalServiceAuth("li-inbound-secret").require(request))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void unconfiguredInboundCredentialRejectsInsteadOfFallingOpen() {
        for (String configured : new String[]{null, "", "   "}) {
            assertThatThrownBy(() -> new InternalServiceAuth(configured).require("anything"))
                    .isInstanceOf(BizException.class)
                    .satisfies(error -> assertThat(((BizException) error).errorCode())
                            .isEqualTo(ErrorCode.UNAVAILABLE));
        }
    }
}
