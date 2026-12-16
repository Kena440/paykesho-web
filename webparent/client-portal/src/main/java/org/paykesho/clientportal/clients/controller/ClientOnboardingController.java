package org.paykesho.clientportal.clients.controller;

import lombok.RequiredArgsConstructor;
import org.commons.enums.KycDocumentType;
import org.paykesho.clientportal.clients.service.ClientOnboardingService;
import org.paykesho.clientportal.clients.service.RegistrationRejectedException;
import org.paykesho.clientportal.kyc.RegistrationKycForm;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.util.EnumMap;
import java.util.Map;

@Controller
@RequiredArgsConstructor
@RequestMapping("/clients/onboarding")
public class ClientOnboardingController {
    private final ClientOnboardingService onboardingService;

    @GetMapping
    public String show(@RequestParam("token") String token, Model model) {
        if (!onboardingService.isInvitationValid(token)) {
            model.addAttribute("message", "This invitation link is invalid, expired or already used. Please contact your employer or PayKesho.");
            model.addAttribute("pageTitle", "Invitation unavailable");
            model.addAttribute("emoji", "128533");
            return "register/password_reset_message";
        }
        model.addAttribute("token", token);
        model.addAttribute("kyc", new RegistrationKycForm());
        model.addAttribute("pageTitle", "Complete PayKesho Registration");
        return "register/onboarding_form";
    }

    @PostMapping
    public String complete(@RequestParam("token") String token,
                           @ModelAttribute("kyc") RegistrationKycForm kyc,
                           @RequestParam("password") String password,
                           @RequestParam("confirmPassword") String confirmPassword,
                           @RequestParam(value = "nrcFront", required = false) MultipartFile nrcFront,
                           @RequestParam(value = "nrcBack", required = false) MultipartFile nrcBack,
                           @RequestParam(value = "payslip", required = false) MultipartFile payslip,
                           @RequestParam(value = "selfie", required = false) MultipartFile selfie,
                           Model model) {
        if (!onboardingService.isInvitationValid(token)) {
            model.addAttribute("message", "This invitation link is invalid, expired or already used. Please contact your employer or PayKesho.");
            model.addAttribute("pageTitle", "Invitation unavailable");
            model.addAttribute("emoji", "128533");
            return "register/password_reset_message";
        }
        if (password == null || !password.equals(confirmPassword)) {
            return showError(model, token, kyc, "The passwords do not match. Please try again.");
        }
        Map<KycDocumentType, MultipartFile> uploads = new EnumMap<>(KycDocumentType.class);
        if (nrcFront != null) uploads.put(KycDocumentType.NRC_FRONT, nrcFront);
        if (nrcBack != null) uploads.put(KycDocumentType.NRC_BACK, nrcBack);
        if (payslip != null) uploads.put(KycDocumentType.PAYSLIP, payslip);
        if (selfie != null) uploads.put(KycDocumentType.SELFIE, selfie);
        try {
            onboardingService.complete(token, kyc, password, uploads);
            model.addAttribute("message", "Your details and KYC documents have been submitted successfully. Your account will remain inactive until PayKesho completes its review. We will notify you when a decision is made.");
            model.addAttribute("pageTitle", "Registration submitted");
            model.addAttribute("emoji", "128522");
            return "register/password_reset_message";
        } catch (RegistrationRejectedException ex) {
            return showError(model, token, kyc, ex.getMessage());
        } catch (Exception ex) {
            return showError(model, token, kyc, "We could not submit your registration. Please check your documents and try again.");
        }
    }

    private String showError(Model model, String token, RegistrationKycForm kyc, String message) {
        model.addAttribute("token", token);
        model.addAttribute("kyc", kyc);
        model.addAttribute("pageTitle", "Complete PayKesho Registration");
        model.addAttribute("errorMessage", message);
        return "register/onboarding_form";
    }
}
