package com.bali.api.auth.login

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

// 네이버 콜백 중계: 인증 없이 접근되고, 고정된 앱 scheme으로만 허용된 파라미터를 넘기는지 실제 필터 체인으로 확인한다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NaverCallbackRelayTest {

    @LocalServerPort
    var port: Int = 0

    // 리다이렉트를 따라가지 않는 클라이언트로 302 응답 자체를 받는다
    private fun get(pathAndQuery: String): HttpResponse<String> = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI.create("http://localhost:$port$pathAndQuery")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun HttpResponse<String>.location() = headers().firstValue("Location").orElse(null)

    @Test
    fun `redirects to the app scheme with code and state, without authentication`() {
        val response = get("/api/v1/auth/naver/callback?code=abc123&state=xyz")

        assertEquals(302, response.statusCode())
        assertEquals("com.younghoon.swayt://naver-callback?code=abc123&state=xyz", response.location())
    }

    @Test
    fun `forwards only allowed parameters and ignores a redirect target from the query`() {
        val response = get("/api/v1/auth/naver/callback?code=abc&redirect_uri=https://evil.example&foo=bar")

        assertEquals("com.younghoon.swayt://naver-callback?code=abc", response.location())
    }

    @Test
    fun `re-encodes values so they cannot inject extra parameters`() {
        val response = get("/api/v1/auth/naver/callback?error=access_denied&error_description=a%20b%26code%3Dforged%2B")

        assertEquals(
            "com.younghoon.swayt://naver-callback?error=access_denied&error_description=a%20b%26code%3Dforged%2B",
            response.location(),
        )
    }

    @Test
    fun `redirects to the bare app scheme when there are no parameters`() {
        assertEquals("com.younghoon.swayt://naver-callback", get("/api/v1/auth/naver/callback").location())
    }
}
