package org.paykesho.backoffice.kyc;

import org.commons.entity.kyc.ClientOnboardingInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientOnboardingInvitationRepository extends JpaRepository<ClientOnboardingInvitation, Long> {
    boolean existsByClient_Id(Integer clientId);
}
