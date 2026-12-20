package com.mockstocks.user.auth;

import com.mockstocks.user.users.UserDto;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    public record RegisterRequest(
            @NotBlank(message = "name is required") @Size(max = 100, message = "name must be at most 100 characters") String name,
            @NotBlank(message = "email is required") @Email(message = "email must be a valid email address") @Size(max = 255) String email,
            @NotBlank(message = "password is required") @Size(min = 8, max = 72, message = "password must be 8 to 72 characters") String password) {
    }

    public record LoginRequest(@NotBlank(message = "email is required") String email,
                               @NotBlank(message = "password is required") String password) {
    }

    /** @param expiresIn seconds until the token expires */
    public record LoginResponse(String token, long expiresIn, UserDto user) {
    }

    private AuthDtos() {
    }
}
