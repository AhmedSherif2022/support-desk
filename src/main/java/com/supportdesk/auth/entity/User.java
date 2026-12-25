package com.supportdesk.auth.entity;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;
import org.hibernate.annotations.ColumnDefault;

import java.time.Duration;
import java.time.Instant;



@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor()
public class User extends BaseEntity {

    @Pattern(regexp = "^[a-z]+[._][a-z]+$", message = "Username must be two lowercase English names separated by '.' or '_'")
    @Column(nullable = false, unique = true, length = 100)
    private String username;


    @Column(nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 150)
    private String fullName;


    @Size(max = 255)
    @NotNull
    @Column(name = "email", nullable = false)
    private String email;



    @ColumnDefault("false")
    @Column(name = "is_verified", nullable = false)
    private Boolean isVerified = false;


    @Size(max = 20)
    @Column(name = "mobile_number", length = 20, nullable = false)
    private String mobileNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Role role;


    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private int failedLoginAttempts = 0;


    private Instant lockedUntil;

    private Instant lastLoginAt;

    private Instant firstFailedLoginAt;// start of the current failure window

    /** E9: the Team Leader this agent reports to; null when none. */
    private Long teamLeaderId;

    @Column(nullable = false)
    private int tokenVersion = 0;

     @Builder
    public User(String username, String passwordHash, String fullName, String email,String mobileNumber,Role role)
    {
        this.username = username;
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.email = email.trim().toLowerCase();
        this.mobileNumber=mobileNumber;
        this.role = role;
    }
    public void assignTeamLeader(User leader)
    {
        if (role != Role.AGENT || leader.getRole() != Role.TEAM_LEADER) {
            throw new IllegalArgumentException("Only an agent can have a leader, and the leader must be a TEAM_LEADER");
        }
        this.teamLeaderId = leader.getId();
    }

    public void revokeTokens()
    {
        this.tokenVersion++;
    }


    public boolean isLocked(Instant now)
    {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }


    public void registerFailedLogin(Instant now, Duration window)
    {
        if (firstFailedLoginAt == null || !now.isBefore(firstFailedLoginAt.plus(window))) {
            this.failedLoginAttempts = 0;       // earlier failures fell out of the window
            this.firstFailedLoginAt = now;
        }
        this.failedLoginAttempts++;
    }


    public void resetFailedLogins()
    {
        this.failedLoginAttempts = 0;
        this.firstFailedLoginAt = null;
    }


    public void lockUntil(Instant until)
    {
        this.lockedUntil = until;
    }


    public void recordLogin(Instant when)
    {
        this.lastLoginAt = when;
        this.lockedUntil = null;
    }
}



