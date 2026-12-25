package com.supportdesk.auth.event;

/** The user logged out and their tokens are revoked. Published inside the logout transaction. */
public record UserLoggedOutEvent(Long userId)
{
}
