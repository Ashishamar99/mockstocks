package com.mockstocks.user.users;

public record UserDto(String userId, String name, String email) {

    public static UserDto of(UserEntity u) {
        return new UserDto(u.getId().toString(), u.getName(), u.getEmail());
    }
}
