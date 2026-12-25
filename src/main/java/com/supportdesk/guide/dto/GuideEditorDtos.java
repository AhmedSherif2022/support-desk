package com.supportdesk.guide.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.MatchRulesDto;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.enums.OutcomeType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** E7-S2 and E7-S4: what the guide editor sends and gets back, and the preview. */
public final class GuideEditorDtos
{
    private GuideEditorDtos()
    {
    }

    private static final String TREE_DESCRIPTION = "The decision tree: start (a step key), steps (key → question, "
            + "answers [key, label, next or outcome], hints [errorCode, answerKey, text]) and outcomes (key → type, "
            + "result, customerScript). Each text can have an Arabic twin: questionAr, labelAr, textAr, resultAr and "
            + "customerScriptAr (E10-S4). Sent as it is in the editor; the validator checks it before it is stored.";

    public record MatchRulesRequest(
            @Schema(description = "The sub-category the guide troubleshoots.", example = "LOGIN_FAILED")
            @NotBlank(message = "Choose the category.") String categoryCode,
            @Schema(description = "The platforms the guide is recommended on.", example = "[\"MOBILE\", \"WEB\"]")
            @NotEmpty(message = "Choose at least one platform.") Set<Platform> platforms,
            @Schema(description = "Error codes that put this guide ahead of a plain category match. May be empty.",
                    example = "[\"ERR_AUTH_503\"]")
            Set<@Size(max = 40, message = "An error code has at most 40 characters.") String> errorCodes)
    {
    }

    public record CreateGuideRequest(
            @Schema(example = "Card blocked after wrong PIN")
            @NotBlank(message = "Write the guide's title.") @Size(max = 150) String title,
            @Schema(description = "One line for the library list.", example = "What to check when a card stops working.",
                    nullable = true)
            @Size(max = 300) String description,
            @Schema(description = "How agents will be matched to this guide once it is live.")
            @NotNull(message = "Set the match rules.") @Valid MatchRulesRequest matchRules,
            @Schema(description = TREE_DESCRIPTION)
            @NotNull(message = "Send the guide tree.") JsonNode tree)
    {
    }

    public record SaveVersionRequest(
            @Schema(description = TREE_DESCRIPTION)
            @NotNull(message = "Send the guide tree.") JsonNode tree,
            @Schema(description = "The draft's match rules. Leave out to keep the ones it has.", nullable = true)
            @Valid MatchRulesRequest matchRules)
    {
    }

    public record SubmitRequest(
            @Schema(description = "Why the guide changed, for the Reviewer.",
                    example = "Customers on app 5.2 see a new error; added a step for it.")
            @NotBlank(message = "Write why the guide changed.") @Size(max = 500) String reason)
    {
    }

    public record EditorVersionDto(
            @Schema(example = "1") Long guideId,
            @Schema(example = "Login failed: server error") String title,
            @Schema(example = "3") int versionNumber,
            @Schema(example = "DRAFT") GuideVersionState state,
            @Schema(description = "The version number this one was copied from; null for a guide's first version.",
                    example = "2", nullable = true) Integer basedOnVersion,
            @Schema(description = "Username of who started the version; null for versions from before E7.",
                    example = "sara.adel", nullable = true) String author,
            @Schema(description = "The author's reason, set on submit.", nullable = true) String changeReason,
            @Schema(nullable = true) Instant submittedAt,
            @Schema(description = "Username of the Reviewer of the last decision.", example = "nour.ibrahim", nullable = true)
            String reviewedBy,
            @Schema(description = "The Reviewer's note: on a DRAFT that was sent back, what to change.", nullable = true)
            String reviewNote,
            @Schema(description = "The rules this version will be matched by once it is live.") MatchRulesDto matchRules,
            @Schema(description = "The stored decision tree.") GuideTree tree,
            @Schema(description = "What is still wrong. A save is refused for every type except UNREACHABLE and EMPTY_OUTCOME; a "
                    + "submit is refused while this list is not empty.") List<GuideProblemDto> problems)
    {
    }

    public record MatchCountDto(
            @Schema(description = "Open tickets agents would see this guide for, if this version were live.",
                    example = "14") long openTickets,
            @Schema(description = "Of those, matched by one of the error codes (shown first to agents).", example = "9")
            long byErrorCode,
            @Schema(description = "Of those, matched only by the category.", example = "5") long byCategoryOnly,
            @Schema(description = "The rules counted.") MatchRulesDto matchRules)
    {
    }

    public record PreviewRequest(
            @Schema(description = "Answer keys in order, from the start step. Empty shows the start step.",
                    example = "[\"latest\", \"yes\"]")
            List<@NotBlank String> answers,
            @Schema(description = "Show the hint written for this error code, as an agent with such a ticket would see.",
                    example = "ERR_AUTH_503", nullable = true)
            String errorCode)
    {
    }

    public record PreviewAnswerDto(
            @Schema(example = "latest") String key,
            @Schema(example = "Yes, the latest version") String label,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String labelAr,
            @Schema(description = "The next step key, or null when this answer ends the guide.", nullable = true)
            String next,
            @Schema(description = "The outcome key, or null when this answer leads to another step.", nullable = true)
            String outcome)
    {
    }

    public record PreviewStepDto(
            @Schema(example = "app-version") String key,
            @Schema(example = "Is the customer on the latest app version?") String question,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String questionAr,
            List<PreviewAnswerDto> answers,
            @Schema(description = "The hint for the previewed error code, if the step has one.", nullable = true)
            String hint,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String hintAr)
    {
    }

    public record PreviewOutcomeDto(
            @Schema(example = "fixed") String key,
            OutcomeType type,
            @Schema(example = "Signed in after the update.") String result,
            @Schema(description = "What the agent reads to the customer.") String customerScript,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String resultAr,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String customerScriptAr)
    {
    }

    public record PreviewTakenDto(
            @Schema(example = "app-version") String stepKey,
            String question,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String questionAr,
            @Schema(example = "latest") String answerKey,
            String answerLabel,
            @Schema(description = "The Arabic text; null when the guide has none, then show the English.", nullable = true) String answerLabelAr)
    {
    }

    public record PreviewDto(
            @Schema(example = "3") int versionNumber,
            @Schema(example = "DRAFT") GuideVersionState state,
            @Schema(description = "The answers given so far, as an agent's run would record them.")
            List<PreviewTakenDto> taken,
            @Schema(description = "True when the answers reached an outcome.") boolean finished,
            @Schema(description = "The step to answer next; null when finished.", nullable = true) PreviewStepDto step,
            @Schema(description = "Where the guide ended; null until finished.", nullable = true)
            PreviewOutcomeDto outcome)
    {
    }
}
