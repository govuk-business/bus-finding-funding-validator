package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;
import uk.gov.business.fundingvalidator.aireading.AiAnswer;
import uk.gov.business.fundingvalidator.constants.AiOutcome;

/**
 * What came of asking the AI reader to read the copy of a page, with its reply if it gave one. It is saved once and
 * never changed, except that the reply is removed when the copy is.
 */
@Entity
@Table(name = "ai_readings")
public class AiReadingEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID pageFetchId;
    // The reader that was asked, by its name.
    private String reader;

    private String outcome;
    private Instant readAt;
    private int tookMs;
    private @Nullable String model;
    private @Nullable String instructionsVersion;
    private @Nullable Integer requestSize;
    private @Nullable Integer replySize;

    // The AiReply, as JSON.
    @JdbcTypeCode(SqlTypes.JSON)
    private @Nullable String reply;

    // Set by the query that removes the replies of copies that have been removed.
    @Column(insertable = false, updatable = false)
    private @Nullable Instant replyRemovedAt;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected AiReadingEntity() {}

    private AiReadingEntity(UUID pageFetchId, String reader, AiOutcome outcome, Instant readAt, long tookMs) {
        this.id = UUID.randomUUID();
        this.pageFetchId = pageFetchId;
        this.reader = reader;
        this.outcome = outcome.code();
        this.readAt = readAt;
        this.tookMs = Math.clamp(tookMs, 0, Integer.MAX_VALUE);
    }

    /** A page that was read. */
    public static AiReadingEntity read(
            UUID pageFetchId, String reader, AiAnswer answer, String reply, Instant readAt, long tookMs) {
        var reading = new AiReadingEntity(pageFetchId, reader, AiOutcome.READ, readAt, tookMs);
        reading.model = answer.model();
        reading.instructionsVersion = answer.instructionsVersion();
        reading.requestSize = Math.max(0, answer.requestSize());
        reading.replySize = Math.max(0, answer.replySize());
        reading.reply = reply;
        return reading;
    }

    /** A page that was not read, and why. */
    public static AiReadingEntity notRead(UUID pageFetchId, String reader, AiOutcome why, Instant readAt, long tookMs) {
        return new AiReadingEntity(pageFetchId, reader, why, readAt, tookMs);
    }

    @Override
    public UUID getId() {
        return id;
    }

    // It is only ever saved when it is made, so there is no need to look for it in the database first. Because of this,
    // the repository's delete and deleteAll do nothing, without saying so. deleteAllInBatch does work.
    @Override
    public boolean isNew() {
        return true;
    }

    public UUID getPageFetchId() {
        return pageFetchId;
    }

    /** The reader that was asked. What read the page can have another name: see {@link #getModel()}. */
    public String getReader() {
        return reader;
    }

    public AiOutcome getOutcome() {
        return AiOutcome.of(outcome);
    }

    public Instant getReadAt() {
        return readAt;
    }

    public int getTookMs() {
        return tookMs;
    }

    /** What read the page. Null if it was not read. */
    public @Nullable String getModel() {
        return model;
    }

    public @Nullable String getInstructionsVersion() {
        return instructionsVersion;
    }

    public @Nullable Integer getRequestSize() {
        return requestSize;
    }

    public @Nullable Integer getReplySize() {
        return replySize;
    }

    /** Null if the page was not read, or if its copy has been removed and the reply with it. */
    public @Nullable String getReply() {
        return reply;
    }

    public @Nullable Instant getReplyRemovedAt() {
        return replyRemovedAt;
    }
}
