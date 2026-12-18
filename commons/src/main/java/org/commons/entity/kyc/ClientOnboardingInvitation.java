package org.commons.entity.kyc;

import lombok.Getter;
import lombok.Setter;
import org.commons.entity.client.Client;

import javax.persistence.*;
import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "client_onboarding_invitations")
public class ClientOnboardingInvitation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false, unique = true)
    private Client client;

    @Column(name = "token_hash", length = 64, nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, columnDefinition = "timestamptz")
    private Instant expiresAt;

    @Column(name = "consumed_at", columnDefinition = "timestamptz")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, columnDefinition = "timestamptz")
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }

    @Transient
    public boolean isUsable(Instant now) {
        return consumedAt == null && expiresAt != null && expiresAt.isAfter(now);
    }
}
