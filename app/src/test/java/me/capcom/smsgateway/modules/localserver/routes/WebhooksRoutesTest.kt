package me.capcom.smsgateway.modules.localserver.routes

import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.gson.gson
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.basic
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import me.capcom.smsgateway.domain.EntitySource
import me.capcom.smsgateway.modules.localserver.LocalServerSettings
import me.capcom.smsgateway.modules.webhooks.WebHooksService
import me.capcom.smsgateway.modules.webhooks.domain.WebHookDTO
import me.capcom.smsgateway.modules.webhooks.domain.WebHookEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebhooksRoutesTest {
    @Test
    fun `registration accepts each new message event name`() {
        listOf(
            "message:sent" to WebHookEvent.MessageSent,
            "message:delivered" to WebHookEvent.MessageDelivered,
            "message:failed" to WebHookEvent.MessageFailed,
            "message:cancelled" to WebHookEvent.MessageCancelled,
        ).forEach { (wire, expected) ->
            val (status, captured, body) = register(wire)

            assertEquals("wire $wire", HttpStatusCode.Created, status)
            assertEquals("wire $wire", expected, captured)
            assertTrue("wire $wire response must echo $wire", body?.contains(wire) == true)
        }
    }

    @Test
    fun `registration still accepts each legacy outgoing event name`() {
        listOf(
            "sms:sent" to WebHookEvent.SmsSent,
            "sms:delivered" to WebHookEvent.SmsDelivered,
            "sms:failed" to WebHookEvent.SmsFailed,
            "sms:cancelled" to WebHookEvent.SmsCancelled,
        ).forEach { (wire, expected) ->
            val (status, captured, _) = register(wire)

            assertEquals("wire $wire", HttpStatusCode.Created, status)
            assertEquals("wire $wire", expected, captured)
        }
    }

    @Test
    fun `unsupported event name is rejected`() {
        val (status, captured, body) = register("message:unknown")

        assertEquals(HttpStatusCode.BadRequest, status)
        assertEquals(null, captured)
        assertTrue("body must describe the error", body?.contains("Unsupported event") == true)
    }

    @Test
    fun `cloud listing requires authentication and explicit opt in`() = testApplication {
        val service = mockk<WebHooksService>()
        val local = WebHookDTO("local", null, "https://example.com/local", WebHookEvent.SmsSent, EntitySource.Local)
        val cloud = local.copy(id = "cloud", source = EntitySource.Cloud)
        every { service.select(EntitySource.Local) } returns listOf(local)
        every { service.select(null) } returns listOf(local, cloud)
        application {
            install(Authentication) {
                basic("auth-basic") { validate { UserIdPrincipal(it.name) } }
            }
            install(ContentNegotiation) { gson() }
            routing {
                authenticate("auth-basic") {
                    route("/webhooks") { WebhooksRoutes(service, mockk()).register(this) }
                }
            }
        }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/webhooks?includeCloud=true").status)
        val defaultList = client.get("/webhooks") { basicAuth("sms", "password") }
        assertEquals("local", defaultList.headers["X-Webhook-Sources"])
        assertTrue(!defaultList.bodyAsText().contains("Cloud"))
        val all = client.get("/webhooks?includeCloud=true") { basicAuth("sms", "password") }
        assertEquals("all", all.headers["X-Webhook-Sources"])
        val body = all.bodyAsText()
        assertTrue(body.contains("Local") && body.contains("Cloud"))
    }

    private data class Result(
        val status: HttpStatusCode,
        val event: WebHookEvent?,
        val body: String?,
    )

    private fun register(wireName: String): Result {
        val service = mockk<WebHooksService>(relaxed = true)
        val settings = mockk<LocalServerSettings>(relaxed = true)
        val captured = slot<WebHookDTO>()

        every { service.replace(EntitySource.Local, capture(captured)) } answers {
            val dto = captured.captured
            if (dto.event == null) {
                throw IllegalArgumentException("Unsupported event")
            }
            dto.copy(id = "wh-1")
        }

        var result: Result? = null
        testApplication {
            application {
                install(Authentication) {
                    basic("auth-basic") {
                        validate { credentials -> UserIdPrincipal(credentials.name) }
                    }
                }
                install(ContentNegotiation) {
                    gson()
                }
                install(StatusPages) {
                    exception<Throwable> { call, cause ->
                        call.respond(
                            if (cause is IllegalArgumentException) HttpStatusCode.BadRequest
                            else HttpStatusCode.InternalServerError,
                            mapOf("message" to (cause.message ?: cause.toString())),
                        )
                    }
                }
                routing {
                    authenticate("auth-basic") {
                        route("/webhook") {
                            WebhooksRoutes(service, settings).register(this)
                        }
                    }
                }
            }

            val response = client.post("/webhook") {
                basicAuth("sms", "password")
                contentType(ContentType.Application.Json)
                setBody(
                    """{"id":null,"deviceId":null,"url":"https://example.com/hook","event":"$wireName","source":"Local"}""",
                )
            }
            result = Result(
                status = response.status,
                event = if (captured.isCaptured) captured.captured.event else null,
                body = response.bodyAsText(),
            )
        }
        return checkNotNull(result)
    }
}
