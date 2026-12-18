package org.paykesho.backoffice.client.controller;

import org.commons.entity.client.Client;
import org.commons.entity.settings.Country;
import org.commons.entity.settings.Setting;
import org.commons.utils.PaykeshoError;
import org.paykesho.backoffice.client.enums.Constants;
import org.paykesho.backoffice.client.service.ClientService;
import org.paykesho.backoffice.client.service.ClientOnboardingService;
import org.paykesho.backoffice.client.dto.ClientOnboardingForm;
import org.paykesho.backoffice.organizations.repository.OrganizationRepository;
import org.springframework.validation.BindingResult;
import org.paykesho.backoffice.kyc.KycReviewService;
import org.paykesho.backoffice.settings.service.SettingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.io.IOException;
import java.util.List;

@Controller
@RequestMapping("/clients")
public class ClientController {
    @Autowired
    private ClientService clientService;
    @Autowired
    private SettingService settingService;
    @Autowired
    private KycReviewService kycReviewService;
    @Autowired
    private ClientOnboardingService onboardingService;
    @Autowired
    private OrganizationRepository organizationRepository;
    @Value("${client.portal.base-url:}")
    private String clientPortalBaseUrl;

    @GetMapping("/create")
    public String showCreateClient(Model model) {
        model.addAttribute("form", new ClientOnboardingForm());
        model.addAttribute("organizationList", organizationRepository.findOrganizationTypesEnabled(true));
        model.addAttribute("pageTitle", "Create Salaried Client");
        return "clients/client_onboarding_form";
    }

    @PostMapping("/create")
    public String createClient(@Valid @org.springframework.web.bind.annotation.ModelAttribute("form") ClientOnboardingForm form,
                               BindingResult bindingResult, Model model,
                               RedirectAttributes redirectAttributes, HttpServletRequest request) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("organizationList", organizationRepository.findOrganizationTypesEnabled(true));
            model.addAttribute("pageTitle", "Create Salaried Client");
            model.addAttribute("error", "Please correct the highlighted details and try again.");
            return "clients/client_onboarding_form";
        }
        try {
            String requestUrl = request.getRequestURL().toString();
            String requestOrigin = requestUrl.substring(0, requestUrl.length() - request.getRequestURI().length());
            // The Worker mounts all portals on one public host. Use an explicit
            // client-portal origin when deployments split hosts; otherwise retain
            // the forwarded public origin (never an internal container address).
            String portalOrigin = clientPortalBaseUrl == null || clientPortalBaseUrl.trim().isEmpty()
                    ? requestOrigin : clientPortalBaseUrl.trim().replaceAll("/+$", "");
            onboardingService.createInvitation(form, portalOrigin + "/clients/onboarding");
            redirectAttributes.addFlashAttribute(Constants.MESSAGE,
                    "Client account created. A secure KYC completion invitation has been queued by email.");
            return Constants.REDIRECT_CUSTOMERS;
        } catch (Exception ex) {
            org.slf4j.LoggerFactory.getLogger(ClientController.class)
                    .warn("Administrator client onboarding failed: {}", ex.getClass().getSimpleName());
            model.addAttribute("organizationList", organizationRepository.findOrganizationTypesEnabled(true));
            model.addAttribute("pageTitle", "Create Salaried Client");
            model.addAttribute("error", ex.getMessage() == null
                    ? "Could not create the client account. Please check the details and try again."
                    : ex.getMessage());
            return "clients/client_onboarding_form";
        }
    }

    @GetMapping("")
    public String showClients(Model model, HttpServletRequest request) {
        List<Client> clientList = clientService.listAll();
        loadCurrencySetting(request);
        model.addAttribute("clientList", clientList);
        model.addAttribute("pageTitle", "Clients");

        return "clients/clients";
    }

    @GetMapping("/{uuid}/enabled/{status}")
    public String updateCustomerEnabledStatus(@PathVariable(name = "uuid") String uuid,
                                              @PathVariable(name = "status") boolean enabled,
                                              RedirectAttributes redirectAttributes,
                                              Model model) throws PaykeshoError {

        Client client = clientService.getByUuid(uuid);
        if (enabled && kycReviewService.blocksActivation(client.getId())) {
            redirectAttributes.addFlashAttribute("error",
                    client.getFullName() + " cannot be enabled until their registration is approved in KYC Review.");
            return Constants.REDIRECT_CUSTOMERS;
        }
        clientService.updateCustomerEnabledStatusByUuid(uuid, enabled);
        String status = enabled ? "enabled" : "has been disabled";
        String operationMSG = client.getFullName() + " has been " + status;
        redirectAttributes.addFlashAttribute(Constants.MESSAGE, operationMSG);
        return Constants.REDIRECT_CUSTOMERS;

    }

    @GetMapping("/view/{uuid}")
    public String viewClientPage(@PathVariable("uuid") String uuid,
                                 Model model,
                                 RedirectAttributes redirectAttributes) {
        try {
            Client client = clientService.getByUuid(uuid);
            model.addAttribute("customer", client);
            model.addAttribute("pageTitle", "Client");
            return "clients/client_view";
        } catch (PaykeshoError paykeshoError) {
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, paykeshoError.getMessage());
            return Constants.REDIRECT_CUSTOMERS;
        }
    }

    @GetMapping("/details/{uuid}")
    public String viewCustomer(@PathVariable("uuid") String uuid,
                               Model model,
                               RedirectAttributes redirectAttributes) throws PaykeshoError {
        try {
            Client client = clientService.getByUuid(uuid);
            model.addAttribute("customer", client);
            return "clients/client_details_modal";
        } catch (PaykeshoError paykeshoError) {
            redirectAttributes.addFlashAttribute("message", paykeshoError.getMessage());
            return Constants.REDIRECT_CUSTOMERS;
        }
    }

    @GetMapping("/edit/{uuid}")
    public String editCustomer(@PathVariable(name = "uuid") String uuid,
                               RedirectAttributes redirectAttributes,
                               Model model) throws PaykeshoError {
        if (uuid == null || uuid.trim().isEmpty()) {
            return Constants.REDIRECT_CUSTOMERS;
        }
        String pageTitle = "Edit Client";

        try {
            Client client = clientService.getByUuid(uuid);
            List<Country> countryList = clientService.countryList();

            model.addAttribute("client", client);
            model.addAttribute("countryList", countryList);
            model.addAttribute("pageTitle", pageTitle);

            return "clients/client_form";
        } catch (PaykeshoError paykeshoError) {
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, paykeshoError.getMessage());
            return Constants.REDIRECT_CUSTOMERS;
        }

    }

    @PostMapping("/save")
    public String saveCustomer(@Valid Client client,
                               Model model,
                               RedirectAttributes redirectAttributes) throws IOException, PaykeshoError {

        try {
            clientService.save(client);
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, "client Operation Successful: " + client.getFullName());
        } catch (Exception ex) {
            String errorMessage = "Failed to save client. Please check your input.";
            if (ex.getMessage() != null && ex.getMessage().contains("Malicious content detected")) {
                errorMessage = "Invalid input detected. Please ensure all fields contain valid data.";
            }
            redirectAttributes.addFlashAttribute("errorMessage", errorMessage);
        }
        
        return Constants.REDIRECT_CUSTOMERS;
    }

    private void loadCurrencySetting(HttpServletRequest request) {
        List<Setting> currencySettings = settingService.getCurrencySettings();
        for (Setting setting : currencySettings) {
            request.setAttribute(setting.getKey(), setting.getValue());
        }
    }
}
