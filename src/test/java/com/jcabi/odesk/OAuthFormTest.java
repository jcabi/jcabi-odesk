/*
 * SPDX-FileCopyrightText: Copyright (c) 2012-2026 Yegor Bugayenko
 * SPDX-License-Identifier: MIT
 */
package com.jcabi.odesk;

import com.jcabi.http.Request;
import com.jcabi.http.Response;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.hamcrest.MatcherAssert;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.scribe.extractors.BaseStringExtractorImpl;
import org.scribe.model.OAuthRequest;
import org.scribe.model.Verb;
import org.scribe.services.HMACSha1SignatureService;

/**
 * Form signing tests for {@link OAuthWire}.
 * @since 1.0
 */
final class OAuthFormTest {

    /**
     * URL includes query parameters as well as the submitted form.
     */
    private static final String URL = "https://example.com/adjustments?query=b%2Bc&query=d";

    /**
     * Case-insensitive media type and repeated fields retain their meaning.
     * @throws IOException If the wire fails
     */
    @Test
    void signsEncodedAndRepeatedFields() throws IOException {
        OAuthFormTest.verifies(
            "content-type", "Application/X-WWW-Form-Urlencoded; charset=UTF-8",
            "&repeat=a+b&repeat=a%2Bb&&encoded%5Bkey%5D=%E4%BD%A0%E5%A5%BD&bare&empty=&eq=x%3Dy&",
            List.of(
                Map.entry("repeat", "a b"), Map.entry("repeat", "a+b"),
                Map.entry("encoded[key]", "你好"), Map.entry("bare", ""),
                Map.entry("empty", ""), Map.entry("eq", "x=y")
            )
        );
    }

    /**
     * Non-form and empty payloads add no parameters to the signature.
     * @throws IOException If the wire fails
     */
    @Test
    void signsOnlyFormParameters() throws IOException {
        OAuthFormTest.verifies("Content-Type", "application/json", "{\"a\":\"b\"}", List.of());
        OAuthFormTest.verifies(
            "Content-Type", "application/x-www-form-urlencoded-other", "a=1", List.of()
        );
        OAuthFormTest.verifies("CONTENT-TYPE", "application/x-www-form-urlencoded", "", List.of());
    }

    /**
     * Verify forwarding and signature against independently supplied fields.
     * @param header Content type header name
     * @param type Media type
     * @param payload Body as transmitted
     * @param fields Decoded fields to sign
     * @throws IOException If the wire fails
     */
    private static void verifies(
        final String header, final String type, final String payload,
        final Collection<Map.Entry<String, String>> fields
    ) throws IOException {
        final Request request = OAuthFormTest.unused(Request.class);
        final Response response = OAuthFormTest.unused(Response.class);
        MatcherAssert.assertThat(
            "the wrapped response is returned unchanged",
            new OAuthWire(
                (self, home, method, headers, content, connect, read) -> {
                    MatcherAssert.assertThat(
                        "the form must not be added to the request URL",
                        home, Matchers.equalTo(OAuthFormTest.URL)
                    );
                    MatcherAssert.assertThat(
                        "the original body bytes must reach the wrapped wire",
                        content.readAllBytes(),
                        Matchers.equalTo(payload.getBytes(StandardCharsets.UTF_8))
                    );
                    OAuthFormTest.signature(headers, fields);
                    return response;
                },
                "key", "secret", "token", "token-secret"
            ).send(
                request, OAuthFormTest.URL, Request.POST, List.of(Map.entry(header, type)),
                new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)), 0, 0
            ),
            Matchers.sameInstance(response)
        );
    }

    /**
     * Verify the actual Authorization header using the expected signed fields.
     * @param headers Request headers
     * @param fields Expected form parameters
     */
    private static void signature(
        final Collection<Map.Entry<String, String>> headers,
        final Collection<Map.Entry<String, String>> fields
    ) {
        final String authorized = headers.stream()
            .filter(entry -> "Authorization".equals(entry.getKey()))
            .findFirst().orElseThrow().getValue();
        final OAuthRequest expected = new OAuthRequest(Verb.POST, OAuthFormTest.URL);
        fields.forEach(field -> expected.addBodyParameter(field.getKey(), field.getValue()));
        String signed = "";
        for (final String part : authorized.substring("OAuth ".length()).split(", ")) {
            final String[] pair = part.split("=", 2);
            final String value = URLDecoder.decode(
                pair[1].substring(1, pair[1].length() - 1), StandardCharsets.UTF_8
            );
            if ("oauth_signature".equals(pair[0])) {
                signed = value;
            } else {
                expected.addOAuthParameter(pair[0], value);
            }
        }
        MatcherAssert.assertThat(
            "the signature must cover exactly the expected parameters",
            signed,
            Matchers.equalTo(
                new HMACSha1SignatureService().getSignature(
                    new BaseStringExtractorImpl().extract(expected), "secret", "token-secret"
                )
            )
        );
    }

    /**
     * The request and response are opaque to the signing wire.
     * @param type Interface
     * @param <T> Interface type
     * @return A test double which must not be called
     */
    private static <T> T unused(final Class<T> type) {
        return type.cast(
            Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    throw new AssertionError(method.getName());
                }
            )
        );
    }
}
