package com.supportticket.api.security;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import com.supportticket.api.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    @Override
    public UserDetails loadUserByUsername(String email) {
        return userRepository.findByEmailIgnoreCase(email).map(UserPrincipal::from).orElseThrow(
                () -> new UsernameNotFoundException("User not found"));
    }

    public UserPrincipal loadById(Long id) {
        return userRepository.findById(id).map(UserPrincipal::from).orElseThrow(
                () -> new UsernameNotFoundException("User not found"));
    }
}
