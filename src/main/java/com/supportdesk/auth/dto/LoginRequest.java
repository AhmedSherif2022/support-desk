package com.supportdesk.auth.dto;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest
        (

        @Schema(description = "Case-insensitive.", example = "mona.hassan")
        @NotBlank(message = "Username is required.")
        @Size(max = 100, message = "Username is too long.")
        String username,

        @Schema(description = "SHA-256 of the password as 64 hex characters, made in the browser so the password itself "
                + "is never sent. Only the local profile also accepts the plain password.",
                example = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")   // of no account: this page is public
        @NotBlank(message = "Password is required.")
        @Size(max = 200, message = "Password is too long.")
        String password
)
{
    @Override
    public String toString()
    {
        return "LoginRequest[username=" + username + ", password=****]";
    }
}