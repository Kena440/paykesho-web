package org.paykesho.clientportal.clients.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.commons.entity.client.Client;
import org.commons.entity.kyc.ClientKycApplication;
import org.commons.entity.kyc.ClientOnboardingInvitation;
import org.commons.entity.kyc.KycDocument;
import org.commons.enums.FileType;
import org.commons.enums.KycDocumentType;
import org.commons.enums.KycStatus;
import org.commons.security.SecurityValidator;
import org.commons.utils.StoredFiles;
import org.paykesho.clientportal.files.service.FileUploadService;
import org.paykesho.clientportal.kyc.ClientKycApplicationRepository;
import org.paykesho.clientportal.kyc.ClientOnboardingInvitationRepository;
import org.paykesho.clientportal.kyc.KycDocumentRepository;
import org.paykesho.clientportal.kyc.RegistrationKycForm;
import org.paykesho.clientportal.notification.general.NotificationClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import javax.validation.ConstraintViolation;
import javax.validation.Validator;
import java.util.Set;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClientOnboardingService {
    private final ClientOnboardingInvitationRepository invitations;
    private final ClientKycApplicationRepository applications;
    private final KycDocumentRepository documentsRepository;
    private final FileUploadService fileUploads;
    private final PasswordEncoder passwordEncoder;
    private final NotificationClient notifications;
    private final Validator validator;

    @Transactional(readOnly = true)
    public boolean isInvitationValid(String token) {
        if (token == null || token.length() < 32 || token.length() > 100) return false;
        return invitations.findByTokenHash(sha256(token))
                .map(i -> i.isUsable(Instant.now()) && !i.getClient().isEnabled())
                .orElse(false);
    }

    @Transactional
    public void complete(String token, RegistrationKycForm kyc, String password,
                         Map<KycDocumentType, MultipartFile> uploads) {
        if (token == null || token.length() < 32 || token.length() > 100) {
            throw new RegistrationRejectedException("This invitation link is invalid or has expired. Please contact PayKesho.");
        }
        ClientOnboardingInvitation invitation = invitations.findByTokenHashForUpdate(sha256(token))
                .orElseThrow(() -> new RegistrationRejectedException("This invitation link is invalid or has expired. Please contact PayKesho."));
        if (!invitation.isUsable(Instant.now()) || invitation.getClient().isEnabled()) {
            throw new RegistrationRejectedException("This invitation link is invalid, expired or already used. Please contact PayKesho.");
        }
        if (applications.findFirstByClient_IdOrderBySubmittedAtDesc(invitation.getClient().getId()).isPresent()) {
            throw new RegistrationRejectedException("A KYC application has already been submitted for this account.");
        }
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new RegistrationRejectedException("Choose a password of at least 12 characters and no more than 72 UTF-8 bytes.");
        }

        Client client = invitation.getClient();
        String first = clean(kyc == null ? null : kyc.getFirstName());
        String middle = clean(kyc == null ? null : kyc.getMiddleName());
        String last = clean(kyc == null ? null : kyc.getLastName());
        String house = clean(kyc == null ? null : kyc.getHouseNumber());
        String road = clean(kyc == null ? null : kyc.getRoad());
        String area = clean(kyc == null ? null : kyc.getArea());
        if (blank(first) || blank(last) || blank(house) || blank(road) || blank(area)) {
            throw new RegistrationRejectedException("Enter your first name, last name and complete residential address.");
        }
        if (first.length() > 100 || last.length() > 100 || (middle != null && middle.length() > 100)
                || house.length() > 50 || road.length() > 45 || area.length() > 45) {
            throw new RegistrationRejectedException("One or more name or address fields exceed the allowed length.");
        }

        Map<KycDocumentType, byte[]> files = readDocuments(uploads);
        // Keep the canonical employer staff-list name on the client record.
        // The employee-entered names are stored on the KYC application and reviewed separately.
        client.setAddress(house + ", " + road + ", " + area);
        client.setPassword(passwordEncoder.encode(password));
        client.setEnabled(false);
        try {
            SecurityValidator.validateAndSanitizeClient(client);
        } catch (SecurityException e) {
            throw new RegistrationRejectedException("Invalid information was detected. Please check your details.");
        }
        Set<ConstraintViolation<Client>> violations = validator.validate(client);
        if (!violations.isEmpty()) {
            throw new RegistrationRejectedException(violations.iterator().next().getMessage() + ".");
        }
        applications.saveAndFlush(newApplication(client, first, middle, last, house, road, area));

        ClientKycApplication application = applications.findFirstByClient_IdOrderBySubmittedAtDesc(client.getId())
                .orElseThrow(() -> new IllegalStateException("KYC application was not saved."));
        for (Map.Entry<KycDocumentType, byte[]> entry : files.entrySet()) {
            MultipartFile original = uploads.get(entry.getKey());
            Long fileId = fileUploads.storeOwnedBytes(entry.getValue(), original.getOriginalFilename(),
                    fileTypeFor(entry.getKey()), client.getUuid(), "KYC " + entry.getKey().getLabel());
            KycDocument document = new KycDocument();
            document.setClientId(client.getId());
            document.setKycApplicationId(application.getId());
            document.setDocumentType(entry.getKey());
            document.setFileUploadId(fileId);
            documentsRepository.save(document);
        }

        invitation.setConsumedAt(Instant.now());
        invitations.save(invitation);
        notifications.sendNotification(client.getEmail(),
                "Your PayKesho KYC documents have been submitted. Your account remains inactive while our team reviews your application.",
                "email");
        log.info("Client {} completed invited onboarding; KYC application {} submitted", client.getId(), application.getId());
    }

    private ClientKycApplication newApplication(Client client, String first, String middle, String last,
                                                String house, String road, String area) {
        ClientKycApplication application = new ClientKycApplication();
        application.setClient(client);
        application.setFirstName(first);
        application.setMiddleName(middle);
        application.setLastName(last);
        application.setHouseNumber(house);
        application.setRoad(road);
        application.setArea(area);
        application.setStatus(KycStatus.SUBMITTED);
        return application;
    }

    private Map<KycDocumentType, byte[]> readDocuments(Map<KycDocumentType, MultipartFile> uploads) {
        Map<KycDocumentType, byte[]> files = new EnumMap<>(KycDocumentType.class);
        for (KycDocumentType type : new KycDocumentType[]{
                KycDocumentType.NRC_FRONT, KycDocumentType.NRC_BACK, KycDocumentType.PAYSLIP}) {
            MultipartFile file = uploads == null ? null : uploads.get(type);
            if (file == null || file.isEmpty()) {
                throw new RegistrationRejectedException("Please attach your " + type.getLabel() + ".");
            }
            try {
                byte[] bytes = file.getBytes();
                String problem = StoredFiles.rejectionReason(bytes, false);
                if (problem != null) throw new RegistrationRejectedException(type.getLabel() + ": " + problem);
                files.put(type, bytes);
            } catch (java.io.IOException e) {
                throw new RegistrationRejectedException("Your " + type.getLabel() + " could not be read. Please try again.");
            }
        }
        MultipartFile selfie = uploads == null ? null : uploads.get(KycDocumentType.SELFIE);
        if (selfie != null && !selfie.isEmpty()) {
            try {
                byte[] bytes = selfie.getBytes();
                String problem = StoredFiles.rejectionReason(bytes, true);
                if (problem != null) throw new RegistrationRejectedException("Selfie: " + problem);
                files.put(KycDocumentType.SELFIE, bytes);
            } catch (java.io.IOException e) {
                throw new RegistrationRejectedException("Your selfie could not be read. Please try again.");
            }
        }
        return files;
    }

    private static FileType fileTypeFor(KycDocumentType type) {
        switch (type) {
            case PAYSLIP: return FileType.payslip;
            case SELFIE: return FileType.selfie;
            case NRC_FRONT:
            case NRC_BACK: return FileType.nrc;
            default: return FileType.photo;
        }
    }

    private static String sha256(String token) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte b : bytes) result.append(String.format("%02x", b));
            return result.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String clean(String value) {
        return value == null ? null : value.trim().replaceAll("\\s+", " ");
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
