package uk.gov.business.fundingvalidator.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * What one call to an AI model cost. It says nothing of the page, and is kept when the page's draft is deleted, so that
 * a month's spending is always the whole of it.
 */
@Entity
@Table(name = "ai_calls")
public class AiCallEntity {

    @Id
    @GeneratedValue
    private UUID id;

    private Instant calledAt;
    private String model;
    private long costMicrodollars;

    /** For the mapping library, which makes an empty one and fills it in. */
    protected AiCallEntity() {}

    public AiCallEntity(Instant calledAt, String model, long costMicrodollars) {
        this.calledAt = calledAt;
        this.model = model;
        this.costMicrodollars = costMicrodollars;
    }

    public String getModel() {
        return model;
    }

    public long getCostMicrodollars() {
        return costMicrodollars;
    }
}
