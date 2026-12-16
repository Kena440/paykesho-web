package org.paykesho.backoffice.client.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.commons.entity.client.Client;
import org.commons.entity.client.ClientBalance;
import org.commons.entity.client.EmployeeRecord;
import org.commons.entity.kyc.ClientOnboardingInvitation;
import org.commons.entity.organization.Organization;
import org.commons.enums.AuthenticationType;
import org.commons.enums.ClientType;
import org.commons.utils.PaykeshoError;
import org.paykesho.backoffice.client.dto.ClientOnboardingForm;
import org.paykesho.backoffice.client.repository.ClientBalanceRepository;
import org.paykesho.backoffice.client.repository.ClientRepository;
import org.paykesho.backoffice.kyc.ClientOnboardingInvitationRepository;
import org.paykesho.backoffice.notification.general.NotificationClient;
import org.paykesho.backoffice.organizations.repository.EmployeeRecordRepository;
import org.paykesho.backoffice.organizations.repository.OrganizationRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClientOnboardingService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ClientRepository clients;
    private final EmployeeRecordRepository employeeRecords;
    private final OrganizationRepository organizations;
    private final ClientBalanceRepository balances;
    private final ClientOnboardingInvitationRepository invitations;
    private final PasswordEncoder passwordEncoder;
    private final NotificationClient notifications;

    @Transactional
    public void createInvitation(ClientOnboardingForm form, String invitationUrlBase) throws PaykeshoError {
        Organization organization = organizations.findById(form.getOrganizationId())
                .orElseThrow(() -> new PaykeshoError("Employer not found."));
        if (!organization.isEnabled() || organization.isDeleted()) {
            throw new PaykeshoError("The selected employer is not active on Paykesho.");
        }

        EmployeeRecord staff = employeeRecords.findByNrcAndOrganization(form.getNrc().trim(), organization);
        if (staff == null || !same(staff.getName(), form.getEmployeeName())
                || !same(staff.getTpin(), form.getTpin())
                || !same(staff.getManNumber(), form.getManNumber())) {
            throw new PaykeshoError("Employee details do not match the selected employer's staff list.");
        }
        if (clients.findByEmail(form.getEmail().trim()) != null) {
            throw new PaykeshoError("An account already exists for this email address.");
        }
        if (clients.existsByNrcAndTpinAndManNumberAndOrganization(
                staff.getNrc(), staff.getTpin(), staff.getManNumber(), organization)) {
            throw new PaykeshoError("An account already exists for these employee details.");
        }

        Client client = new Client();
        client.setName(staff.getName().trim());
        client.setNrc(staff.getNrc().trim());
        client.setTpin(staff.getTpin().trim());
        client.setManNumber(staff.getManNumber().trim());
        client.setEmail(form.getEmail().trim().toLowerCase());
        client.setPhoneNumber(form.getPhoneNumber().trim());
        client.setClientIncome(form.getClientIncome());
        client.setAddress(""); // Completed by the employee during the invitation flow.
        client.setOrganization(organization);
        client.setClientType(ClientType.FORMAL);
        client.setAuthenticationType(AuthenticationType.DATABASE);
        client.setEnabled(false);
        client.setAccountNonLocked(true);
        client.setCreatedTime(new Date());
        client.setPassword(passwordEncoder.encode(randomToken()));
        client.setVerificationCode(randomToken());
        Client saved = clients.save(client);

        ClientBalance balance = new ClientBalance();
        balance.setClient(saved);
        balance.setCurrentBalance(BigDecimal.ZERO);
        balance.setAvailableBalance(BigDecimal.ZERO);
        balance.setHeldBalance(BigDecimal.ZERO);
        balance.setLastUpdate(new Date());
        balances.save(balance);

        String rawToken = randomToken();
        ClientOnboardingInvitation invitation = new ClientOnboardingInvitation();
        invitation.setClient(saved);
        invitation.setTokenHash(sha256(rawToken));
        invitation.setExpiresAt(Instant.now().plus(48, ChronoUnit.HOURS));
        invitations.save(invitation);

        String url = invitationUrlBase + "?token=" + rawToken;
        String message = "<p>You have been invited to complete your PayKesho account setup.</p>"
                + "<p>Use the secure link below within 48 hours to confirm your details, upload your NRC and latest payslip, and set your password.</p>"
                + "<p><a href=\"" + escape(url) + "\">Complete PayKesho registration</a></p>"
                + "<p>Your account will remain inactive until PayKesho completes its KYC review.</p>";
        if (!notifications.sendNotification(saved.getEmail(), message, "email")) {
            throw new PaykeshoError("The account was not created because the invitation email could not be queued. Please try again.");
        }
        log.info("Created inactive salaried client account {} and queued onboarding invitation", saved.getId());
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
