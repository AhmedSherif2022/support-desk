package com.supportdesk.ticket.controller;

import com.supportdesk.TestUsernames;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.JwtService;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.repository.TicketRepository;
import com.supportdesk.customer.enums.Segment;
import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.repository.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OpenByCategoryIntegrationTest
{
    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private TicketCategoryRepository categoryRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private JwtService jwtService;

    private User agentA;
    private User agentB;
    private String tokenA;
    private String tokenB;
    private Customer customer;

    @BeforeEach
    void setUp()
    {
        agentA = createUser("agenta", Role.AGENT);
        agentB = createUser("agentb", Role.AGENT);
        tokenA = "Bearer " + jwtService.generateToken(agentA).token();
        tokenB = "Bearer " + jwtService.generateToken(agentB).token();

        customer = customerRepository.findAll().stream().findFirst().orElseGet(() ->
                customerRepository.save(new Customer("CIF-" + UUID.randomUUID().toString().substring(0, 6),
                        "Test Customer", "12345678901234", "+201012345678",
                        java.time.LocalDate.of(1990, 1, 1),
                        Segment.RETAIL, "EN")));
    }

    @Test
    void agentASeesOnlyTheirOwnOpenTicketsAndSubCategoriesGroupUnderParent() throws Exception
    {
        TicketCategory authParent = categoryRepository.findByCodeIgnoreCase("AUTHENTICATION").orElseThrow();
        TicketCategory loginFailedSub = categoryRepository.findByCodeIgnoreCase("LOGIN_FAILED").orElseThrow();
        TicketCategory otpParent = categoryRepository.findByCodeIgnoreCase("OTP").orElseThrow();

        // Agent A has 2 open tickets under AUTHENTICATION (via LOGIN_FAILED subcategory) and 1 resolved
        createTicket(agentA, loginFailedSub, TicketStatus.NEW);
        createTicket(agentA, loginFailedSub, TicketStatus.TROUBLESHOOTING);
        createTicket(agentA, loginFailedSub, TicketStatus.RESOLVED); // resolved is excluded
        createTicket(agentA, authParent, TicketStatus.CLOSED); // closed is excluded

        // Agent B has open ticket under AUTHENTICATION and OTP
        createTicket(agentB, loginFailedSub, TicketStatus.NEW);
        createTicket(agentB, otpParent, TicketStatus.NEW);

        // Agent A should see openCount=2 for AUTHENTICATION, 0 for OTP, totalOpen=2
        mockMvc.perform(get("/api/tickets/open-by-category").header(HttpHeaders.AUTHORIZATION, tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOpen").value(2))
                .andExpect(jsonPath("$.categories[?(@.code == 'AUTHENTICATION')].openCount").value(hasItem(2)))
                .andExpect(jsonPath("$.categories[?(@.code == 'OTP')].openCount").value(hasItem(0)));

        // Agent B should see openCount=1 for AUTHENTICATION, 1 for OTP, totalOpen=2
        mockMvc.perform(get("/api/tickets/open-by-category").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOpen").value(2))
                .andExpect(jsonPath("$.categories[?(@.code == 'AUTHENTICATION')].openCount").value(hasItem(1)))
                .andExpect(jsonPath("$.categories[?(@.code == 'OTP')].openCount").value(hasItem(1)));
    }

    @Test
    void nonAgentRoleGetsForbidden() throws Exception
    {
        User admin = createUser("admin", Role.GUIDE_ADMIN);
        String adminToken = "Bearer " + jwtService.generateToken(admin).token();

        mockMvc.perform(get("/api/tickets/open-by-category").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private User createUser(String prefix, Role role)
    {
        String username = TestUsernames.unique(prefix);
        String mobile = String.format("+2096%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return userRepository.save(new User(username, "$2a$10$unused", "Test " + prefix,
                username + "@test.local", mobile, role));
    }

    private Ticket createTicket(User agent, TicketCategory category, TicketStatus status)
    {
        Instant now = Instant.now();
        Long number = ticketRepository.nextTicketNumber();
        Ticket ticket = new Ticket(number, customer, category, "Test " + number, "Test description",
                TicketPriority.HIGH, TicketOrigin.MANUAL, null, null, null, agent, now, now.plusSeconds(3600));
        ticket.assignTo(agent);
        if (status != TicketStatus.NEW) {
            ticket.moveTo(status, now);
        }
        return ticketRepository.save(ticket);
    }
}
