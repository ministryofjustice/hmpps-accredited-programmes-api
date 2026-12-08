package uk.gov.justice.digital.hmpps.hmppsaccreditedprogrammesapi.integration

import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

class ApiExceptionHandlerIntegrationTest : IntegrationTestBase() {

  @Test
  fun `request to an unknown endpoint returns 404`() {
    webTestClient.get()
      .uri("/some-url-not-found")
      .header(HttpHeaders.AUTHORIZATION, jwtAuthHelper.bearerToken())
      .exchange()
      .expectStatus().isNotFound
      .expectBody()
      .jsonPath("$.status").isEqualTo(404)
  }

  @Test
  fun `request with an unsupported HTTP method returns 405 with the allowed methods`() {
    webTestClient.delete()
      .uri("/courses")
      .header(HttpHeaders.AUTHORIZATION, jwtAuthHelper.bearerToken())
      .exchange()
      .expectStatus().isEqualTo(HttpStatus.METHOD_NOT_ALLOWED)
      .expectHeader().exists(HttpHeaders.ALLOW)
      .expectBody()
      .jsonPath("$.status").isEqualTo(405)
  }

  @Test
  fun `request denied by method security returns 403`() {
    webTestClient.get()
      .uri("/queue-admin/get-dlq-messages/${domainEventQueue.dlqName}")
      .header(HttpHeaders.AUTHORIZATION, jwtAuthHelper.bearerToken())
      .exchange()
      .expectStatus().isForbidden
      .expectBody()
      .jsonPath("$.status").isEqualTo(403)
  }
}
