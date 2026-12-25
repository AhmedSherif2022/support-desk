package com.supportdesk.auth.repository;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
public interface UserRepository extends JpaRepository<User, Long>
{
    Optional<User> findByUsernameIgnoreCase(String username);
    Optional<User> findByUsername(String username);

    boolean existsByUsernameIgnoreCase(String username);

    @Query("select u.id from User u where u.id in :ids and u.active = true")
    List<Long> findActiveIds(Collection<Long> ids);

    @Query("select u.id from User u where u.role = :role and u.active = true")
    List<Long> findActiveIdsByRole(Role role);

    /** The agent's leader, only while that user is active and still has the given role. */
    @Query("select leader.id from User agent, User leader where agent.id = :agentId "
            + "and leader.id = agent.teamLeaderId and leader.role = :role and leader.active = true")
    Optional<Long> findActiveLeaderId(Long agentId, Role role);
}
