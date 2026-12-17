package com.bali.api.auth.login

import com.bali.api.auth.jwt.TokenPair
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriUtils
import java.net.URI

// 소셜 로그인 및 토큰 재발급/폐기 API 엔드포인트를 처리하는 REST 컨트롤러
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "소셜 로그인 인증 API")
class AuthController(
    private val socialLoginService: SocialLoginService,
    private val authTokenService: AuthTokenService,
) {
    // provider 토큰을 검증해 로그인/가입 처리 후 access/refresh 토큰 쌍을 발급한다
    @Operation(summary = "소셜 로그인", description = "provider 토큰을 검증해 로그인/가입 처리 후 access/refresh 토큰 쌍을 발급한다")
    @PostMapping("/login")
    fun login(@Valid @RequestBody request: SocialLoginRequest): ResponseEntity<TokenPair> {
        val tokens = socialLoginService.login(request.provider, request.token, request.email, request.authorizationCode, request.state)
        return ResponseEntity.ok(tokens)
    }

    // 네이버 콘솔이 커스텀 scheme 콜백을 받지 않아, https로 받은 결과를 앱으로 넘기기만 한다 (코드 교환·저장 없음).
    // 대상은 고정(open redirect 방지)이고 허용한 파라미터만 다시 인코딩해 전달한다
    @Operation(summary = "네이버 콜백 중계", description = "네이버 인가 결과(code/state/error)를 앱 scheme으로 302 리다이렉트한다")
    @GetMapping("/naver/callback")
    fun naverCallback(
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        @RequestParam(name = "error_description", required = false) errorDescription: String?,
    ): ResponseEntity<Unit> {
        val query = listOf("code" to code, "state" to state, "error" to error, "error_description" to errorDescription)
            .mapNotNull { (name, value) -> value?.let { "$name=${UriUtils.encode(it, Charsets.UTF_8)}" } }
            .joinToString("&")
        val location = if (query.isEmpty()) NAVER_APP_CALLBACK else "$NAVER_APP_CALLBACK?$query"
        return ResponseEntity.status(HttpStatus.FOUND)
            .header(HttpHeaders.LOCATION, URI.create(location).toString())
            .cacheControl(CacheControl.noStore())
            .build()
    }

    // 유효한 refresh token으로 access/refresh 토큰 쌍을 재발급한다 (기존 refresh token은 폐기됨)
    @Operation(summary = "토큰 재발급", description = "유효한 refresh token으로 access/refresh 토큰 쌍을 재발급한다. 기존 refresh token은 폐기된다")
    @PostMapping("/refresh")
    fun refresh(@Valid @RequestBody request: RefreshRequest): ResponseEntity<TokenPair> {
        val tokens = authTokenService.refresh(request.refreshToken)
        return ResponseEntity.ok(tokens)
    }

    // refresh token을 폐기한다 (로그아웃)
    @Operation(summary = "로그아웃", description = "refresh token을 폐기한다")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@Valid @RequestBody request: RefreshRequest) {
        authTokenService.logout(request.refreshToken)
    }

    private companion object {
        const val NAVER_APP_CALLBACK = "com.younghoon.swayt://naver-callback"
    }
}
