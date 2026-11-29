package com.supportticket.api.security;

import java.io.IOException;
import org.springframework.http.HttpHeaders;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR = "auth_error";
    private final JwtService jwtService;
    private final CustomUserDetailsService cds;
    private final TokenDenylistService tdl;

    public JwtAuthenticationFilter(JwtService jwtService, CustomUserDetailsService cds, TokenDenylistService tld) {
        this.jwtService = jwtService;
        this.cds = cds;
        this.tdl = tld;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {

        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header == null || !header.startsWith("Bearer ")) {
            chain.doFilter(request, response);
            return;
        }

        try {
            Claims claims = jwtService.parse(header.substring(7));
            if (tdl.isDenied(claims.getId())) {
                request.setAttribute(AUTH_ERROR, "Access token revoked");
                chain.doFilter(request, response);
                return;
            }
            UserPrincipal principal = cds.loadById(Long.parseLong(claims.getSubject()));

            if (principal.isEnabled()) {
                var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
                auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(auth);
            } else {
                request.setAttribute(AUTH_ERROR, "Account is disabled");
            }
        } catch (ExpiredJwtException e) {
            request.setAttribute(AUTH_ERROR, "Access token expired");
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException e) {
            request.setAttribute(AUTH_ERROR, "Invalid access token");
        }

        chain.doFilter(request, response);
    }
}
