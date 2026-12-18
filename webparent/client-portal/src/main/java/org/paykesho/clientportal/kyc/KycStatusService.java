package org.paykesho.clientportal.kyc;

import org.commons.entity.kyc.ClientKycApplication;
import org.commons.enums.KycStatus;
import org.springframework.stereotype.Service;

import java.util.Optional;

/** Whether a client has been cleared by back-office KYC review. */
@Service
public class KycStatusService {

    private final ClientKycApplicationRepository applications;
    private final ClientOnboardingInvitationRepository invitations;

    public KycStatusService(ClientKycApplicationRepository applications,
                            ClientOnboardingInvitationRepository invitations) {
        this.applications = applications;
        this.invitations = invitations;
    }

    public Optional<KycStatus> latestStatus(Integer clientId) {
        if (clientId == null) return Optional.empty();
        return applications.findFirstByClient_IdOrderBySubmittedAtDesc(clientId).map(ClientKycApplication::getStatus);
    }

    /**
     * True if the latest KYC application is approved. Accounts with no KYC
     * application remain compatible only when they were not created by the
     * administrator-invitation flow.
     */
    public boolean isCleared(Integer clientId) {
        Optional<KycStatus> status = latestStatus(clientId);
        if (status.isPresent()) return status.get() == KycStatus.APPROVED;
        return !invitations.existsByClient_Id(clientId);
    }

    /** Message for a client whose account is not active because of KYC review, or null. */
    public String pendingMessage(Integer clientId) {
        return latestStatus(clientId).map(s -> {
            if (s.isOpen()) {
                return s == KycStatus.MORE_INFO_REQUIRED
                        ? "Paykesho needs more information to approve your registration. Please contact support"
                        : "Your registration is being reviewed. You can sign in once Paykesho approves it";
            }
            if (s == KycStatus.REJECTED) {
                return "Your registration was not approved. Please contact support";
            }
            return null;
        }).orElse(null);
    }
}
