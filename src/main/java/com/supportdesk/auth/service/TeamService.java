package com.supportdesk.auth.service;

import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** E9: who leads whom. */
@Service
@RequiredArgsConstructor
public class TeamService
{
    private final UserRepository userRepository;

    /** The agent's active Team Leader; empty when the agent has none. */
    @Transactional(readOnly = true)
    public Optional<Long> teamLeaderOf(Long agentId)
    {
        return userRepository.findActiveLeaderId(agentId, Role.TEAM_LEADER);
    }
}