package org.paykesho.clientportal.kyc;

import org.commons.entity.kyc.ClientOnboardingInvitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import javax.persistence.LockModeType;

import java.util.Optional;

public interface ClientOnboardingInvitationRepository extends JpaRepository<ClientOnboardingInvitation, Long> {
    Optional<ClientOnboardingInvitation> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from ClientOnboardingInvitation i where i.tokenHash = ?1")
    Optional<ClientOnboardingInvitation> findByTokenHashForUpdate(String tokenHash);
    boolean existsByClient_Id(Integer clientId);
}
