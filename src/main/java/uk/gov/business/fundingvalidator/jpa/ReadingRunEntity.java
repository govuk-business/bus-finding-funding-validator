package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One time through the pages of the published schemes. */
@Entity
@Table(name = "reading_runs")
public class ReadingRunEntity {

    @Id
    private UUID id;

    private Instant startedAt;
    private @Nullable Instant finishedAt;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected ReadingRunEntity() {}

    public ReadingRunEntity(Instant startedAt) {
        this.id = UUID.randomUUID();
        this.startedAt = startedAt;
    }

    public UUID getId() {
        return id;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }
}
