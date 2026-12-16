package org.paykesho.clientportal.kyc;

import org.commons.entity.kyc.ClientOnboardingInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ClientOnboardingInvitationRepository extends JpaRepository<ClientOnboardingInvitation, Long> {
    Optional<ClientOnboardingInvitation> findByTokenHash(String tokenHash);
    boolean existsByClient_Id(Integer clientId);
}
