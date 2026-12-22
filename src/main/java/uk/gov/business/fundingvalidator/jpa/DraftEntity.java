package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DraftState;

/** A scheme read from one or more pages, for a person to review. Its pages are the checks that point to it. */
@Entity
@Table(name = "drafts")
public class DraftEntity {

    @Id
    private UUID id;

    // Null until it is saved. A change to a draft that has changed since it was read is refused.
    @Version
    private @Nullable Integer version;

    private String state;

    // The DraftContent, as JSON.
    @JdbcTypeCode(SqlTypes.JSON)
    private String content;

    private Instant createdAt;
    private Instant builtAt;
    private @Nullable Instant textRemovedAt;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected DraftEntity() {}

    public DraftEntity(String content, Instant time) {
        this.id = UUID.randomUUID();
        this.state = DraftState.WAITING_FOR_REVIEW.code();
        this.content = content;
        this.createdAt = time;
        this.builtAt = time;
    }

    public void built(String content, Instant time) {
        this.content = content;
        this.builtAt = time;
    }

    /** Takes the text from its pages out of it. It is never built again after that. */
    public void textRemoved(String content, Instant time) {
        this.content = content;
        this.textRemovedAt = time;
    }

    public UUID getId() {
        return id;
    }

    public DraftState getState() {
        return DraftState.of(state);
    }

    public String getContent() {
        return content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getBuiltAt() {
        return builtAt;
    }

    public @Nullable Instant getTextRemovedAt() {
        return textRemovedAt;
    }
}
