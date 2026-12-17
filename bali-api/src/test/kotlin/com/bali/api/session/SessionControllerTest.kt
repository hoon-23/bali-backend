package com.bali.api.session

import com.bali.api.auth.jwt.JwtTokenProvider
import com.bali.core.exercise.Exercise
import com.bali.core.exercise.ExerciseRepository
import com.bali.core.exercise.ExerciseScope
import com.bali.core.exercise.ExerciseType
import com.bali.core.exercise.MuscleGroup
import com.bali.core.template.TemplateCategory
import com.bali.core.template.TemplateItem
import com.bali.core.template.WorkoutTemplate
import com.bali.core.session.SessionStatus
import com.bali.core.session.WorkoutSession
import com.bali.core.session.WorkoutSessionRepository
import com.bali.core.template.WorkoutTemplateRepository
import com.bali.core.user.AuthProvider
import com.bali.infra.exercise.ExerciseJpaRepository
import com.bali.infra.user.UserJpaEntity
import com.bali.infra.user.UserJpaRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.context.transaction.TestTransaction
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SessionControllerTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtTokenProvider: JwtTokenProvider
    @Autowired lateinit var userJpaRepository: UserJpaRepository
    @Autowired lateinit var exerciseRepository: ExerciseRepository
    @Autowired lateinit var exerciseJpaRepository: ExerciseJpaRepository
    @Autowired lateinit var templateRepository: WorkoutTemplateRepository
    @Autowired lateinit var workoutSessionRepository: WorkoutSessionRepository
    @Autowired lateinit var objectMapper: ObjectMapper

    // 테스트용 사용자를 만들고 (JWT, userId) 쌍을 반환
    private fun issueTokenForNewUser(): Pair<String, UUID> {
        val entity = userJpaRepository.save(
            UserJpaEntity(email = "session-test@example.com", provider = AuthProvider.GOOGLE, providerId = "sub-session-${System.nanoTime()}")
        )
        return jwtTokenProvider.generateToken(entity.id, entity.email) to entity.id
    }

    // 테스트용 STRENGTH 종목을 저장하고 id 반환
    private fun savedStrengthExerciseId(): UUID =
        exerciseRepository.save(
            Exercise(id = null, name = "세션테스트벤치프레스", variant = null, muscleGroup = MuscleGroup.CHEST, type = ExerciseType.STRENGTH, scope = ExerciseScope.GLOBAL, ownerId = null)
        ).id!!

    // 테스트용 CARDIO 종목을 저장하고 id 반환
    private fun savedCardioExerciseId(): UUID =
        exerciseRepository.save(
            Exercise(id = null, name = "세션테스트러닝", variant = null, muscleGroup = MuscleGroup.CARDIO, type = ExerciseType.CARDIO, scope = ExerciseScope.GLOBAL, ownerId = null)
        ).id!!

    // STRENGTH 종목의 빈 세션을 만들고 (sessionId, logId)를 반환
    private fun createSessionWithLog(token: String, exerciseId: UUID): Pair<String, String> {
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()
        val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()
        return sessionId to logId
    }

    @Test
    fun `POST sessions templateId로 호출하면 템플릿 items를 target 스냅샷으로 복사한다`() {
        val (token, userId) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val template = templateRepository.save(
            WorkoutTemplate(
                id = null, userId = userId, category = TemplateCategory.PUSH, name = "템플릿",
                items = listOf(TemplateItem.create(ExerciseType.STRENGTH, exerciseId, 0, targetSets = 3, targetReps = 10, targetWeight = BigDecimal("60.0"))),
            )
        )
        val body = """{"date":"2026-08-06","templateId":"${template.id}"}"""

        mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.logs[0].targetSets").value(3))
            .andExpect(jsonPath("$.logs[0].completed").value(false))
            .andExpect(jsonPath("$.title").value("템플릿"))
    }

    @Test
    fun `템플릿이 소프트 삭제된 후에도 title은 종목 이름 조합으로 정상 반환된다`() {
        val (token, userId) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val template = templateRepository.save(
            WorkoutTemplate(
                id = null, userId = userId, category = TemplateCategory.PUSH, name = "삭제될템플릿",
                items = listOf(TemplateItem.create(ExerciseType.STRENGTH, exerciseId, 0, targetSets = 3, targetReps = 10, targetWeight = BigDecimal("60.0"))),
            )
        )
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":"${template.id}"}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()
        templateRepository.softDelete(template.id!!)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.title").value("세션테스트벤치프레스"))
    }

    @Test
    fun `템플릿 없이 종목을 1개 추가한 세션의 title은 그 종목 이름이다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, _) = createSessionWithLog(token, exerciseId)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.title").value("세션테스트벤치프레스"))
    }

    @Test
    fun `템플릿 없이 종목을 여러 개 추가한 세션의 title은 첫 종목 외 N개 형식이다`() {
        val (token, _) = issueTokenForNewUser()
        val strengthId = savedStrengthExerciseId()
        val cardioId = savedCardioExerciseId()
        val (sessionId, _) = createSessionWithLog(token, strengthId)
        val addBody = """{"addItems":[{"exerciseId":"$cardioId","sortOrder":1,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.title").value("세션테스트벤치프레스 외 1개"))
    }

    @Test
    fun `POST sessions templateId 없이 호출하면 빈 세션이 생성된다`() {
        val (token, _) = issueTokenForNewUser()
        val body = """{"date":"2026-08-06","templateId":null}"""

        mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.logs.length()").value(0))
            .andExpect(jsonPath("$.title").value("빈 세션"))
    }

    @Test
    fun `POST sessions는 date와 무관하게 항상 status SCHEDULED로 생성된다`() {
        val (token, _) = issueTokenForNewUser()
        val body = """{"date":"2020-01-01","templateId":null}"""

        mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("SCHEDULED"))
    }

    @Test
    fun `PATCH sessions id status로 전이하면 반영되고, 생략하면 기존 status가 유지된다`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"IN_PROGRESS"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("IN_PROGRESS"))

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"addItems":[]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
    }

    // COMPLETED 전이 응답의 xp: 하루 2세션까지 100 XP, 3번째는 0 XP(DAILY_LIMIT), 전이가 아닌 PATCH는 xp가 null
    @Test
    fun `COMPLETED로 전이하는 PATCH 응답에 xp 내역이 담기고 하루 한도를 넘으면 DAILY_LIMIT이다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val logBody = """{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null}"""
        // 완료 로그가 있는 세션을 만들고 COMPLETED로 전이한 응답을 반환
        fun completeNewSession(): com.fasterxml.jackson.databind.JsonNode {
            val (sessionId, logId) = createSessionWithLog(token, exerciseId)
            mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(logBody))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.xp").doesNotExist())
            val body = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
                .andExpect(status().isOk).andReturn().response.contentAsString
            return objectMapper.readTree(body).get("xp")
        }

        val first = completeNewSession()
        org.junit.jupiter.api.Assertions.assertEquals(100, first.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(100, first.get("baseXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(0, first.get("bonusXp").asInt())
        org.junit.jupiter.api.Assertions.assertTrue(first.get("zeroReason").isNull)
        org.junit.jupiter.api.Assertions.assertEquals(0, first.get("before").get("totalXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(100, first.get("after").get("currentXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(1000, first.get("after").get("xpForNextLevel").asInt())

        org.junit.jupiter.api.Assertions.assertEquals(200, completeNewSession().get("after").get("totalXp").asInt())

        val third = completeNewSession()
        org.junit.jupiter.api.Assertions.assertEquals(0, third.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals("DAILY_LIMIT", third.get("zeroReason").asText())
        org.junit.jupiter.api.Assertions.assertEquals(200, third.get("after").get("totalXp").asInt())
    }

    // 완료 해제(completed=false만 전송): actual 값과 setTimings는 그대로 유지되고, 다시 completed=true로 PATCH하면 갱신된다. 세션이 COMPLETED여도 허용된다
    @Test
    fun `로그 PATCH에 completed false만 보내면 완료만 해제되고 actual 값과 setTimings는 유지되며 다시 완료할 수 있다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)
        val url = "/api/v1/sessions/$sessionId/logs/$logId"
        val timings = """[{"setIndex":0,"startedAt":"2026-10-04T01:00:00Z","endedAt":"2026-10-04T01:01:00Z"}]"""

        mockMvc.perform(patch(url).header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"setTimings":$timings}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.completed").value(true))

        mockMvc.perform(patch(url).header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"completed":false}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.completed").value(false))
            .andExpect(jsonPath("$.actualSets").value(3))
            .andExpect(jsonPath("$.actualReps").value(10))
            .andExpect(jsonPath("$.actualWeight").value(60.0))
            .andExpect(jsonPath("$.setTimings.length()").value(1))

        mockMvc.perform(patch(url).header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":true,"actualSets":4,"actualReps":8,"actualWeight":65.0}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.completed").value(true))
            .andExpect(jsonPath("$.actualSets").value(4))
            .andExpect(jsonPath("$.setTimings.length()").value(1))

        // 세션이 COMPLETED가 된 뒤에는 인정 등급이 내려가는 해제를 거절한다
        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
            .andExpect(status().isOk)
        mockMvc.perform(patch(url).header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"completed":false}"""))
            .andExpect(status().isBadRequest)
    }

    // 부분 수행: 완료 체크 없이 기록만 남기고 COMPLETED로 종료하면 50 XP(partial=true), 연속 보너스 없음. 시작일(2026-10-03) 이전 날짜는 소급하지 않아 0 XP
    @Test
    fun `완료 체크 없이 기록된 세트가 2개 이상이면 COMPLETED 시 50 XP 부분 수행이고 시작일 이전은 0 XP이다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        // 날짜와 기록값으로 세션을 만들고(completed 생략) COMPLETED로 종료한 xp 응답을 반환
        fun finish(date: String, actualSets: Int): com.fasterxml.jackson.databind.JsonNode {
            val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"$date","templateId":null}"""))
                .andExpect(status().isCreated).andReturn().response.contentAsString
            val sessionId = objectMapper.readTree(created).get("id").asText()
            val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0}]}"""))
                .andExpect(status().isOk).andReturn().response.contentAsString
            val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()
            mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
                .content("""{"actualSets":$actualSets,"actualReps":10,"actualWeight":0}"""))
                .andExpect(status().isOk).andExpect(jsonPath("$.completed").value(false))
            val body = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
                .andExpect(status().isOk).andReturn().response.contentAsString
            return objectMapper.readTree(body).get("xp")
        }

        val partial = finish("2026-10-03", actualSets = 2)
        org.junit.jupiter.api.Assertions.assertEquals(50, partial.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(50, partial.get("baseXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals(0, partial.get("bonusXp").asInt())
        org.junit.jupiter.api.Assertions.assertTrue(partial.get("partial").asBoolean())
        org.junit.jupiter.api.Assertions.assertTrue(partial.get("zeroReason").isNull)

        val oneSet = finish("2026-10-04", actualSets = 1)
        org.junit.jupiter.api.Assertions.assertEquals(0, oneSet.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals("NO_COMPLETED_LOG", oneSet.get("zeroReason").asText())
        org.junit.jupiter.api.Assertions.assertFalse(oneSet.get("partial").asBoolean())

        val beforeStart = finish("2026-10-02", actualSets = 3)
        org.junit.jupiter.api.Assertions.assertEquals(0, beforeStart.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals("NO_COMPLETED_LOG", beforeStart.get("zeroReason").asText())
    }

    // 기준일(2026-10-02) 이후 세션은 세트·횟수 없이 완료 체크만 하면 0 XP, 기록이 있으면 100 XP. 기준일 이전 날짜는 소급하지 않아 완료 체크만으로 인정
    @Test
    fun `기준일 이후 세션은 세트 횟수가 없으면 NO_COMPLETED_LOG이고 이전 날짜 세션은 완료 체크만으로 인정된다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        // 날짜와 실제 수행값으로 세션을 완료하고 xp 응답을 반환
        fun complete(date: String, actualSets: Int, actualReps: Int): com.fasterxml.jackson.databind.JsonNode {
            val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"$date","templateId":null}"""))
                .andExpect(status().isCreated).andReturn().response.contentAsString
            val sessionId = objectMapper.readTree(created).get("id").asText()
            val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0}]}"""
            val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
                .andExpect(status().isOk).andReturn().response.contentAsString
            val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()
            mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
                .content("""{"completed":true,"actualSets":$actualSets,"actualReps":$actualReps,"actualWeight":null,"actualDurationSeconds":null,"actualPace":null}"""))
                .andExpect(status().isOk)
            val body = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
                .andExpect(status().isOk).andReturn().response.contentAsString
            return objectMapper.readTree(body).get("xp")
        }

        val emptyAfterCutoff = complete("2026-10-02", actualSets = 0, actualReps = 0)
        org.junit.jupiter.api.Assertions.assertEquals(0, emptyAfterCutoff.get("earnedXp").asInt())
        org.junit.jupiter.api.Assertions.assertEquals("NO_COMPLETED_LOG", emptyAfterCutoff.get("zeroReason").asText())

        val performedAfterCutoff = complete("2026-10-03", actualSets = 3, actualReps = 10)
        org.junit.jupiter.api.Assertions.assertEquals(100, performedAfterCutoff.get("earnedXp").asInt())

        val emptyBeforeCutoff = complete("2026-09-20", actualSets = 0, actualReps = 0)
        org.junit.jupiter.api.Assertions.assertEquals(100, emptyBeforeCutoff.get("earnedXp").asInt())
    }

    // 완료 로그가 없는 세션을 COMPLETED로 바꾸면 0 XP(NO_COMPLETED_LOG), 이미 COMPLETED인 세션의 재요청은 xp가 null
    @Test
    fun `완료 로그 없이 COMPLETED로 전이하면 xp는 NO_COMPLETED_LOG이고 재요청은 xp가 null이다`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, _) = createSessionWithLog(token, savedStrengthExerciseId())

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.xp.earnedXp").value(0))
            .andExpect(jsonPath("$.xp.zeroReason").value("NO_COMPLETED_LOG"))
        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.xp").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    fun `ABANDONED 세션은 응답에 ABANDONED로 내려오고 PATCH로 COMPLETED로 복구할 수 있고, 완료한 뒤에는 되돌릴 수 없다`() {
        val (token, userId) = issueTokenForNewUser()
        val abandoned = workoutSessionRepository.save(
            WorkoutSession(id = null, userId = userId, date = LocalDate.of(2026, 9, 24), templateId = null, status = SessionStatus.ABANDONED, logs = emptyList())
        )

        mockMvc.perform(get("/api/v1/sessions/${abandoned.id}").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ABANDONED"))
        mockMvc.perform(patch("/api/v1/sessions/${abandoned.id}").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"COMPLETED"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
        mockMvc.perform(patch("/api/v1/sessions/${abandoned.id}").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"SCHEDULED"}"""))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id date를 바꾸면 반영되고, 생략하면 기존 date가 유지된다`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-09-25","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"status":"IN_PROGRESS","date":"2026-09-22"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.date").value("2026-09-22"))
            .andExpect(jsonPath("$.status").value("IN_PROGRESS"))

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"addItems":[]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.date").value("2026-09-22"))
    }

    @Test
    fun `PATCH sessions id perceivedDifficulty로 체감 난이도를 기록하면 반영되고, 생략하면 기존 값이 유지된다`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"perceivedDifficulty":7}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.perceivedDifficulty").value(7))

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"addItems":[]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.perceivedDifficulty").value(7))
    }

    @Test
    fun `PATCH sessions id perceivedDifficulty가 1에서 10 범위 밖이면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"perceivedDifficulty":11}"""))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `GET sessions from to 호출하면 기간 내 세션만 반환한다`() {
        val (token, _) = issueTokenForNewUser()
        mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated)
        mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-01-01","templateId":null}"""))
            .andExpect(status().isCreated)

        mockMvc.perform(get("/api/v1/sessions").param("from", "2026-08-01").param("to", "2026-08-31").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content[*].date", everyItem(equalTo("2026-08-06"))))
            .andExpect(jsonPath("$.hasNext").value(false))
    }

    @Test
    fun `같은 날짜에 여러 세션을 예약하면 GET sessions from to 조회에 전부 포함된다`() {
        val (token, _) = issueTokenForNewUser()
        repeat(3) {
            mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-09-21","templateId":null}"""))
                .andExpect(status().isCreated)
        }

        mockMvc.perform(get("/api/v1/sessions").param("from", "2026-09-21").param("to", "2026-09-21").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(3))
    }

    @Test
    fun `GET sessions는 size보다 세션이 많으면 hasNext true와 nextCursor를 반환하고, 그 cursor로 이어서 조회하면 나머지가 반환된다`() {
        val (token, _) = issueTokenForNewUser()
        listOf("2026-08-01", "2026-08-02", "2026-08-03").forEach { date ->
            mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"$date","templateId":null}"""))
                .andExpect(status().isCreated)
        }

        val firstPage = mockMvc.perform(get("/api/v1/sessions").param("size", "2").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.content[0].date").value("2026-08-03"))
            .andExpect(jsonPath("$.content[1].date").value("2026-08-02"))
            .andExpect(jsonPath("$.hasNext").value(true))
            .andReturn().response.contentAsString
        val nextCursor = objectMapper.readTree(firstPage).get("nextCursor").asText()

        mockMvc.perform(get("/api/v1/sessions").param("size", "2").param("cursor", nextCursor).header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(1))
            .andExpect(jsonPath("$.content[0].date").value("2026-08-01"))
            .andExpect(jsonPath("$.hasNext").value(false))
            .andExpect(jsonPath("$.nextCursor").doesNotExist())
    }

    @Test
    fun `GET sessions에 유효하지 않은 cursor를 넘기면 400 반환`() {
        val (token, _) = issueTokenForNewUser()

        mockMvc.perform(get("/api/v1/sessions").param("cursor", "not-a-valid-cursor").header("Authorization", "Bearer $token"))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `GET sessions에 size 범위를 벗어난 값을 넘기면 400 반환`() {
        val (token, _) = issueTokenForNewUser()

        mockMvc.perform(get("/api/v1/sessions").param("size", "0").header("Authorization", "Bearer $token"))
            .andExpect(status().isBadRequest)
        mockMvc.perform(get("/api/v1/sessions").param("size", "101").header("Authorization", "Bearer $token"))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `GET sessions id 호출시 다른 유저 소유 세션이면 404 반환`() {
        val (ownerToken, _) = issueTokenForNewUser()
        val (otherToken, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $ownerToken").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $otherToken"))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `PATCH sessions id addItems로 즉흥 추가하면 target null이 허용된다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        val patchBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs.length()").value(1))
            .andExpect(jsonPath("$.logs[0].targetSets").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    fun `PATCH sessions id updateItems로 exerciseId를 바꾸면 같은 logId가 유지된 채 종목만 바뀐다`() {
        val (token, _) = issueTokenForNewUser()
        val originalExerciseId = savedStrengthExerciseId()
        val substituteExerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()
        val addBody = """{"addItems":[{"exerciseId":"$originalExerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()

        val patchBody = """{"addItems":[],"updateItems":[{"logId":"$logId","exerciseId":"$substituteExerciseId","sortOrder":0,"targetSets":5,"targetReps":5,"targetWeight":80.0,"targetDurationSeconds":null,"targetPace":null}],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs.length()").value(1))
            .andExpect(jsonPath("$.logs[0].id").value(logId))
            .andExpect(jsonPath("$.logs[0].exerciseId").value(substituteExerciseId.toString()))
            .andExpect(jsonPath("$.logs[0].targetSets").value(5))
    }

    @Test
    fun `PATCH sessions id removeLogIds로 삭제하면 목록에서 사라진다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()

        val removeBody = """{"addItems":[],"updateItems":[],"removeLogIds":["$logId"]}"""
        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(removeBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs.length()").value(0))
    }

    @Test
    fun `PATCH sessions id updateItems에 세션에 속하지 않는 logId를 넣으면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        val patchBody = """{"addItems":[],"updateItems":[{"logId":"${UUID.randomUUID()}","exerciseId":"$exerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id removeLogIds에 세션에 속하지 않는 logId를 넣으면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        val patchBody = """{"addItems":[],"updateItems":[],"removeLogIds":["${UUID.randomUUID()}"]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id 같은 요청에서 updateItems 검증에 실패하면 addItems도 커밋되지 않는다`() {
        val (token, userId) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        // 클래스 레벨 @Transactional 롤백에 기대지 않고 실제 커밋/롤백 경계를 만들어야
        // PATCH 내부에서 setRollbackOnly()된 트랜잭션의 실제 반영 여부를 관찰할 수 있다
        TestTransaction.flagForCommit()
        TestTransaction.end()
        TestTransaction.start()

        val patchBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[{"logId":"${UUID.randomUUID()}","exerciseId":"$exerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isBadRequest)

        // PATCH 트랜잭션은 require() 실패로 rollback-only 상태가 됐을 뿐 아직 물리적으로 롤백되지 않았다.
        // flagForCommit() 없이 end()를 호출하면 기본값(롤백)으로 종료되어 addItems insert가 실제로 버려진다
        // (반대로 flagForCommit()을 호출하면 이미 rollback-only인 트랜잭션에 커밋을 시도하다 UnexpectedRollbackException이 발생한다)
        TestTransaction.end()
        TestTransaction.start()

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs.length()").value(0))

        // 위 flagForCommit()으로 세션/종목/유저가 실제 커밋되어 클래스 레벨 @Transactional 롤백으로는
        // 지워지지 않으므로, 로컬 DB에 테스트 데이터가 누적되지 않게 직접 정리하고 그 삭제도 커밋한다
        workoutSessionRepository.deleteById(UUID.fromString(sessionId))
        exerciseJpaRepository.deleteById(exerciseId)
        userJpaRepository.deleteById(userId)
        TestTransaction.flagForCommit()
        TestTransaction.end()
        TestTransaction.start()
    }

    @Test
    fun `PATCH sessions id logs logId 호출하면 actual값과 completed를 기록한다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()
        val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()

        val patchLogBody = """{"completed":true,"actualSets":5,"actualReps":8,"actualWeight":70.0,"actualDurationSeconds":null,"actualPace":null}"""
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchLogBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.completed").value(true))
            .andExpect(jsonPath("$.actualSets").value(5))
    }

    @Test
    fun `PATCH sessions id logs logId 호출시 STRENGTH 종목에 actualDurationSeconds를 넣으면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()
        val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val afterAdd = mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val logId = objectMapper.readTree(afterAdd).get("logs").get(0).get("id").asText()

        val patchLogBody = """{"completed":true,"actualSets":null,"actualReps":null,"actualWeight":null,"actualDurationSeconds":600,"actualPace":null}"""
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchLogBody))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id logs logId 호출하면 setTimings를 저장하고 GET 응답에도 포함된다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)

        val patchLogBody = """
            {"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null,
             "setTimings":[
               {"setIndex":0,"startedAt":"2026-08-18T10:00:00Z","endedAt":"2026-08-18T10:00:45Z"},
               {"setIndex":1,"startedAt":"2026-08-18T10:02:10Z","endedAt":"2026-08-18T10:02:58Z"}
             ]}
        """.trimIndent()
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchLogBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.setTimings.length()").value(2))
            .andExpect(jsonPath("$.setTimings[0].setIndex").value(0))
            .andExpect(jsonPath("$.setTimings[0].startedAt").value("2026-08-18T10:00:00Z"))

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].setTimings.length()").value(2))
    }

    @Test
    fun `PATCH sessions id logs logId 호출시 CARDIO 종목에 setTimings를 넣으면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedCardioExerciseId()
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)

        val patchLogBody = """
            {"completed":true,"actualSets":null,"actualReps":null,"actualWeight":null,"actualDurationSeconds":600,"actualPace":null,
             "setTimings":[{"setIndex":0,"startedAt":"2026-08-18T10:00:00Z","endedAt":"2026-08-18T10:00:45Z"}]}
        """.trimIndent()
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchLogBody))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id logs logId 호출시 setTiming의 endedAt이 startedAt보다 빠르면 400 반환`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)

        val patchLogBody = """
            {"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null,
             "setTimings":[{"setIndex":0,"startedAt":"2026-08-18T10:00:45Z","endedAt":"2026-08-18T10:00:00Z"}]}
        """.trimIndent()
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchLogBody))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `PATCH sessions id logs logId 호출시 setTimings를 생략하면 기존 값이 유지된다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)

        val firstPatchBody = """
            {"completed":false,"actualSets":null,"actualReps":null,"actualWeight":null,"actualDurationSeconds":null,"actualPace":null,
             "setTimings":[{"setIndex":0,"startedAt":"2026-08-18T10:00:00Z","endedAt":"2026-08-18T10:00:45Z"}]}
        """.trimIndent()
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(firstPatchBody))
            .andExpect(status().isOk)

        val secondPatchBody = """{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null,"setTimings":null}"""
        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(secondPatchBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.setTimings.length()").value(1))
    }

    // Task 10의 updateItems(exerciseId 교체)와 이 태스크의 PATCH .../logs/{logId}(actual 기록)가
    // 함께 있어야 검증 가능한 회귀 시나리오: 완료 기록 후 종목을 변형하면 completed/actual이 초기화되는지
    @Test
    fun `PATCH sessions id updateItems로 종목을 변형하면 이전에 기록한 completed와 actual값이 초기화된다`() {
        val (token, userId) = issueTokenForNewUser()
        val originalExerciseId = savedStrengthExerciseId()
        val substituteExerciseId = savedStrengthExerciseId()
        val template = templateRepository.save(
            WorkoutTemplate(
                id = null, userId = userId, category = TemplateCategory.PUSH, name = "템플릿",
                items = listOf(TemplateItem.create(ExerciseType.STRENGTH, originalExerciseId, 0, targetSets = 3, targetReps = 10, targetWeight = BigDecimal("60.0"))),
            )
        )
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":"${template.id}"}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionJson = objectMapper.readTree(created)
        val sessionId = sessionJson.get("id").asText()
        val logId = sessionJson.get("logs").get(0).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null}"""))
            .andExpect(status().isOk)

        val patchBody = """{"addItems":[],"updateItems":[{"logId":"$logId","exerciseId":"$substituteExerciseId","sortOrder":0,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].exerciseId").value(substituteExerciseId.toString()))
            .andExpect(jsonPath("$.logs[0].completed").value(false))
            .andExpect(jsonPath("$.logs[0].actualSets").value(org.hamcrest.Matchers.nullValue()))
    }

    // Fix 1 회귀 테스트: updateItems에서 exerciseId가 그대로면(sortOrder/target*만 변경) completed/actual*가 보존돼야 한다
    @Test
    fun `PATCH sessions id updateItems로 exerciseId가 그대로인 항목을 수정하면 completed와 actual값이 보존된다`() {
        val (token, userId) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val template = templateRepository.save(
            WorkoutTemplate(
                id = null, userId = userId, category = TemplateCategory.PUSH, name = "템플릿",
                items = listOf(TemplateItem.create(ExerciseType.STRENGTH, exerciseId, 0, targetSets = 3, targetReps = 10, targetWeight = BigDecimal("60.0"))),
            )
        )
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":"${template.id}"}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionJson = objectMapper.readTree(created)
        val sessionId = sessionJson.get("id").asText()
        val logId = sessionJson.get("logs").get(0).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":60.0,"actualDurationSeconds":null,"actualPace":null}"""))
            .andExpect(status().isOk)

        // exerciseId는 동일하게 유지한 채 sortOrder만 변경
        val patchBody = """{"addItems":[],"updateItems":[{"logId":"$logId","exerciseId":"$exerciseId","sortOrder":1,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}],"removeLogIds":[]}"""

        mockMvc.perform(patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(patchBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].sortOrder").value(1))
            .andExpect(jsonPath("$.logs[0].completed").value(true))
            .andExpect(jsonPath("$.logs[0].actualSets").value(3))
            .andExpect(jsonPath("$.logs[0].actualReps").value(10))
            .andExpect(jsonPath("$.logs[0].actualWeight").value(60.0))
    }

    @Test
    fun `DELETE sessions id 호출하면 세션을 삭제하고 204를 반환한다`() {
        val (token, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(delete("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isNoContent)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `DELETE sessions id 호출시 다른 유저 소유 세션이면 404 반환하고 삭제되지 않는다`() {
        val (ownerToken, _) = issueTokenForNewUser()
        val (otherToken, _) = issueTokenForNewUser()
        val created = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $ownerToken").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-06","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = objectMapper.readTree(created).get("id").asText()

        mockMvc.perform(delete("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $otherToken"))
            .andExpect(status().isNotFound)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $ownerToken"))
            .andExpect(status().isOk)
    }

    @Test
    fun `DELETE sessions id 호출시 존재하지 않는 id면 404 반환한다`() {
        val (token, _) = issueTokenForNewUser()

        mockMvc.perform(delete("/api/v1/sessions/${UUID.randomUUID()}").header("Authorization", "Bearer $token"))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `같은 종목으로 새 세션을 만들면 log의 lastWeight에 이전 세션의 actualWeight가 채워진다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (firstSessionId, firstLogId) = createSessionWithLog(token, exerciseId)
        mockMvc.perform(patch("/api/v1/sessions/$firstSessionId/logs/$firstLogId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":true,"actualSets":3,"actualReps":10,"actualWeight":65.5,"actualDurationSeconds":null,"actualPace":null}"""))
            .andExpect(status().isOk)

        val addBody = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":0,"targetSets":null,"targetReps":null,"targetWeight":null,"targetDurationSeconds":null,"targetPace":null}],"updateItems":[],"removeLogIds":[]}"""
        val secondCreated = mockMvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content("""{"date":"2026-08-13","templateId":null}"""))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val secondSessionId = objectMapper.readTree(secondCreated).get("id").asText()

        mockMvc.perform(patch("/api/v1/sessions/$secondSessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(addBody))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].lastWeight").value(65.5))

        mockMvc.perform(get("/api/v1/sessions/$secondSessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].lastWeight").value(65.5))
    }

    @Test
    fun `이전 기록이 없는 종목의 lastWeight는 null이다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()

        val (sessionId, _) = createSessionWithLog(token, exerciseId)

        mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logs[0].lastWeight").value(org.hamcrest.Matchers.nullValue()))
    }

    // --- 완료 세션 수정 시 XP 어뷰징 방지 ---

    private val tierMessage = "완료한 운동은 경험치 인정 결과가 달라지는 수정을 할 수 없어요"
    private val lockedMessage = "완료한 운동의 상태와 날짜는 바꿀 수 없어요"

    private fun patchSession(token: String, sessionId: String, body: String) = mockMvc.perform(
        patch("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON).content(body),
    )

    private fun patchLog(token: String, sessionId: String, logId: String, completed: Boolean, sets: Int, weight: Double = 60.0) = mockMvc.perform(
        patch("/api/v1/sessions/$sessionId/logs/$logId").header("Authorization", "Bearer $token").contentType(MediaType.APPLICATION_JSON)
            .content("""{"completed":$completed,"actualSets":$sets,"actualReps":10,"actualWeight":$weight,"actualDurationSeconds":null,"actualPace":null}"""),
    )

    // 2026-12-01 세션을 만들고, 주어진 기록(없으면 미기록)을 남긴 뒤 COMPLETED로 바꾼다
    private fun completedSession(token: String, exerciseId: UUID, record: Pair<Boolean, Int>?): Pair<String, String> {
        val (sessionId, logId) = createSessionWithLog(token, exerciseId)
        patchSession(token, sessionId, """{"date":"2026-12-01"}""").andExpect(status().isOk)
        record?.let { patchLog(token, sessionId, logId, it.first, it.second).andExpect(status().isOk) }
        patchSession(token, sessionId, """{"status":"COMPLETED"}""").andExpect(status().isOk)
        return sessionId to logId
    }

    @Test
    fun `완료 세션에 기록을 채워 NONE에서 FULL로 올리면 400`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, logId) = completedSession(token, savedStrengthExerciseId(), record = null)

        patchLog(token, sessionId, logId, completed = true, sets = 3)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error").value(tierMessage))
    }

    @Test
    fun `완료 세션의 PARTIAL 기록을 완료 체크해 FULL로 올리면 400`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, logId) = completedSession(token, savedStrengthExerciseId(), record = false to 2)

        patchLog(token, sessionId, logId, completed = true, sets = 2).andExpect(status().isBadRequest)
    }

    @Test
    fun `FULL 완료 세션은 무게와 세트 수정이 허용된다`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, logId) = completedSession(token, savedStrengthExerciseId(), record = true to 3)

        patchLog(token, sessionId, logId, completed = true, sets = 5, weight = 80.0).andExpect(status().isOk)
    }

    @Test
    fun `FULL 완료 세션의 완료 체크를 풀거나 로그를 지워 등급이 내려가면 400`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, logId) = completedSession(token, savedStrengthExerciseId(), record = true to 3)

        patchSession(token, sessionId, """{"removeLogIds":["$logId"]}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error").value(tierMessage))
    }

    @Test
    fun `완료 세션에 target 종목을 추가하는 것은 허용된다`() {
        val (token, _) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, _) = completedSession(token, exerciseId, record = true to 3)
        val add = """{"addItems":[{"exerciseId":"$exerciseId","sortOrder":1,"targetSets":3,"targetReps":10,"targetWeight":60.0,"targetDurationSeconds":null,"targetPace":null}]}"""

        patchSession(token, sessionId, add).andExpect(status().isOk)
    }

    @Test
    fun `완료 세션의 상태를 되돌리면 400`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, _) = completedSession(token, savedStrengthExerciseId(), record = true to 3)

        patchSession(token, sessionId, """{"status":"IN_PROGRESS"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error").value(lockedMessage))
    }

    @Test
    fun `완료 세션의 날짜를 바꾸면 400이고 같은 값은 허용된다`() {
        val (token, _) = issueTokenForNewUser()
        val (sessionId, _) = completedSession(token, savedStrengthExerciseId(), record = true to 3)

        patchSession(token, sessionId, """{"date":"2026-12-02"}""").andExpect(status().isBadRequest)
        patchSession(token, sessionId, """{"date":"2026-12-01","status":"COMPLETED"}""").andExpect(status().isOk)
    }

    @Test
    fun `거절된 로그 수정은 저장되지 않는다`() {
        val (token, userId) = issueTokenForNewUser()
        val exerciseId = savedStrengthExerciseId()
        val (sessionId, logId) = completedSession(token, exerciseId, record = null)
        // 요청 트랜잭션의 실제 롤백을 보려면 준비 데이터를 먼저 커밋해야 한다
        TestTransaction.flagForCommit()
        TestTransaction.end()

        // 단언이 실패해도 커밋한 데이터가 로컬 DB에 남지 않도록 finally에서 정리한다
        try {
            patchLog(token, sessionId, logId, completed = true, sets = 3).andExpect(status().isBadRequest)
            mockMvc.perform(get("/api/v1/sessions/$sessionId").header("Authorization", "Bearer $token"))
                .andExpect(jsonPath("$.logs[0].completed").value(false))
                .andExpect(jsonPath("$.logs[0].actualSets").isEmpty)
        } finally {
            TestTransaction.start()
            workoutSessionRepository.deleteById(UUID.fromString(sessionId))
            exerciseJpaRepository.deleteById(exerciseId)
            userJpaRepository.deleteById(userId)
            TestTransaction.flagForCommit()
            TestTransaction.end()
        }
    }
}
