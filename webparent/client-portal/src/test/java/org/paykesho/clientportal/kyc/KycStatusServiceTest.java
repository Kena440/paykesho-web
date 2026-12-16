package org.paykesho.clientportal.kyc;

import org.commons.enums.KycStatus;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KycStatusServiceTest {
    private final ClientKycApplicationRepository applications = mock(ClientKycApplicationRepository.class);
    private final ClientOnboardingInvitationRepository invitations = mock(ClientOnboardingInvitationRepository.class);
    private final KycStatusService service = new KycStatusService(applications, invitations);

    @Test
    void invitedAccountWithoutApplicationIsNotCleared() {
        when(applications.findFirstByClient_IdOrderBySubmittedAtDesc(12)).thenReturn(Optional.empty());
        when(invitations.existsByClient_Id(12)).thenReturn(true);

        assertFalse(service.isCleared(12));
    }

    @Test
    void legacyAccountWithoutApplicationOrInvitationRemainsCompatible() {
        when(applications.findFirstByClient_IdOrderBySubmittedAtDesc(13)).thenReturn(Optional.empty());
        when(invitations.existsByClient_Id(13)).thenReturn(false);

        assertTrue(service.isCleared(13));
    }

    @Test
    void approvalIsRequiredWhenApplicationExists() {
        when(applications.findFirstByClient_IdOrderBySubmittedAtDesc(14))
                .thenReturn(Optional.of(application(KycStatus.SUBMITTED)));
        assertFalse(service.isCleared(14));
    }

    @Test
    void approvedApplicationClearsAccount() {
        when(applications.findFirstByClient_IdOrderBySubmittedAtDesc(15))
                .thenReturn(Optional.of(application(KycStatus.APPROVED)));
        assertTrue(service.isCleared(15));
    }

    private org.commons.entity.kyc.ClientKycApplication application(KycStatus status) {
        org.commons.entity.kyc.ClientKycApplication application = new org.commons.entity.kyc.ClientKycApplication();
        application.setStatus(status);
        return application;
    }
}
