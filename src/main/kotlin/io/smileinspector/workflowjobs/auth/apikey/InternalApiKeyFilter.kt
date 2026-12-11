package io.smileinspector.workflowjobs.auth.apikey

import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.RequestFilter
import io.micronaut.http.annotation.ServerFilter
import io.micronaut.web.router.RouteAttributes
import jakarta.inject.Singleton

@MustBeDocumented
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class InternalApi

// Match the route, not the path: the router also accepts a path that ends with a slash.
@Singleton
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class InternalApiKeyFilter(private val internalApiKeyValidator: InternalApiKeyValidator) {

    // Do not make this suspend: Micronaut throws an NPE in a suspending @RequestFilter.
    @RequestFilter
    fun verifyApiKey(request: HttpRequest<*>) {
        val route = RouteAttributes.getRouteMatch(request).orElse(null) ?: return
        if (route.annotationMetadata.hasAnnotation(InternalApi::class.java)) {
            internalApiKeyValidator.verify(request.headers[INTERNAL_API_KEY_HEADER])
        }
    }
}
