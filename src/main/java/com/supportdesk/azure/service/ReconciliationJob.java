package com.supportdesk.azure.service;

import com.supportdesk.azure.client.AzureDevOpsClient;
import com.supportdesk.azure.client.AzureDevOpsClient.WorkItem;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.enums.SyncStatus;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.incident.repository.IncidentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * E5-S4: every 15 minutes, re-read the work items we believe are SYNCED and apply any change a missed webhook left
 * behind. It uses the same {@link AzureEventProcessor}, so an old revision is skipped and the audit row says
 * RECONCILIATION. One broken work item never stops the others.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReconciliationJob
{
    private final EscalationRepository escalationRepository;
    private final IncidentRepository incidentRepository;
    private final AzureDevOpsClient client;
    private final AzureEventProcessor processor;

    @Scheduled(fixedDelayString = "${supportdesk.azure.reconciliation.interval:15m}",
            initialDelayString = "${supportdesk.azure.reconciliation.initial-delay:1m}")
    public void run()
    {
        runOnce();
    }

    /** Public so a test can run it directly, like OutboxWorker.runOnce(). Returns how many work items it re-read. */
    public int runOnce()
    {
        Set<Long> ids = new LinkedHashSet<>(escalationRepository.findWorkItemIdsBySyncStatus(SyncStatus.SYNCED));
        ids.addAll(incidentRepository.findWorkItemIdsBySyncStatus(SyncStatus.SYNCED));

        int read = 0;
        for (Long id : ids) {
            try {
                WorkItem workItem = client.getWorkItem(id);
                processor.process(new AzureWorkItemEvent(id, workItem.revision(), workItem.state(), null, null, null),
                        "RECONCILIATION");
                read++;
            } catch (RuntimeException e) {
                log.warn("Reconciliation could not read work item {}: {}", id, e.getMessage());
            }
        }
        return read;
    }
}
