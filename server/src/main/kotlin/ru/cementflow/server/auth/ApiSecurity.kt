package ru.cementflow.server.auth

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock

@Configuration
internal class ApiSecurity {
    @Bean
    fun passwords(): PasswordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder()

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun apiSecurityFilterChain(http: HttpSecurity, auth: AuthService): SecurityFilterChain {
        return http
            .csrf { it.disable() }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .logout { it.disable() }
            .requestCache { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .exceptionHandling {
                it.authenticationEntryPoint { _, response, _ -> error(response, 401, "Войдите в аккаунт") }
                it.accessDeniedHandler { _, response, _ -> error(response, 403, "Недостаточно прав") }
            }
            .authorizeHttpRequests {
                it.requestMatchers(
                    HttpMethod.POST, "/api/auth/register", "/api/auth/login", "/api/auth/logout",
                    "/api/auth/totp/setup", "/api/auth/totp/confirm", "/api/auth/totp/verify",
                ).permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/auth/profile").authenticated()
                it.requestMatchers("/api/admin/**").hasRole(AccountRole.ADMIN.name)
                it.requestMatchers(HttpMethod.GET, "/api/products").permitAll()
                it.requestMatchers(HttpMethod.POST, "/api/orders").hasRole(AccountRole.CUSTOMER.name)
                it.requestMatchers(HttpMethod.POST, "/api/orders/*/assign", "/api/orders/*/status")
                    .hasRole(AccountRole.EMPLOYEE.name)
                it.requestMatchers(HttpMethod.GET, "/api/orders", "/api/orders/*")
                    .hasAnyRole(AccountRole.CUSTOMER.name, AccountRole.EMPLOYEE.name)
                it.anyRequest().denyAll()
            }
            .addFilterBefore(BearerSessionFilter(auth), UsernamePasswordAuthenticationFilter::class.java)
            .build()
    }

    private fun error(response: HttpServletResponse, status: Int, message: String) {
        response.status = status
        response.contentType = "application/json"
        response.characterEncoding = "UTF-8"
        response.writer.write("""{"message":"$message"}""")
    }
}

private class BearerSessionFilter(private val auth: AuthService) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val account = auth.authenticated(bearerToken(request.getHeader(HttpHeaders.AUTHORIZATION)))
        if (account != null) {
            val context = SecurityContextHolder.createEmptyContext()
            context.authentication = UsernamePasswordAuthenticationToken.authenticated(
                account, null, listOf(SimpleGrantedAuthority("ROLE_${account.role.name}")),
            )
            SecurityContextHolder.setContext(context)
        }
        chain.doFilter(request, response)
    }
}
