package com.supportticket.api.security;

import java.io.IOException;
import org.springframework.security.core.AuthenticationException;

import org.springframework.http.HttpHeaders;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import com.supportticket.api.common.utils.ErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        String details = (String) request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR);
        if (details == null)
            details = "Authentication is required to access this resources";

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ;
        ErrorResponseWriter.write(response, 401, "Unauthorized", details);
    }

}
