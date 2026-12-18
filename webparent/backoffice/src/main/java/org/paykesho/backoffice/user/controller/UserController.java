package org.paykesho.backoffice.user.controller;

import org.commons.entity.Role;
import org.commons.entity.User;
import org.commons.enums.FileType;
import org.commons.utils.PaykeshoError;
import org.paykesho.backoffice.files.dto.FileAccessResponse;
import org.paykesho.backoffice.files.dto.FileUploadResponse;
import org.paykesho.backoffice.files.service.FileUploadService;
import org.paykesho.backoffice.user.enums.Constants;
import org.paykesho.backoffice.user.fileHandlers.UserCSVExporter;
import org.paykesho.backoffice.user.fileHandlers.UserExcelExporter;
import org.paykesho.backoffice.user.fileHandlers.UserPDFExporter;
import org.paykesho.backoffice.user.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import javax.servlet.http.HttpServletResponse;
import javax.transaction.Transactional;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
// import java.util.Objects; // Unused import

@Controller
@RequestMapping("/users")
public class UserController {

    @Autowired
    private UserService userService;
    @Autowired
    private FileUploadService fileUploadService;

    @GetMapping("")
    public String listAllUsersByPage(Model model) {
        model.addAttribute("pageTitle", "List Merchants");
        model.addAttribute("userList", userService.listAll());
        return "users/users";
    }


    @GetMapping("/new")
    public String newUser(Model model) {
        String pageTitle = "New User";
        User user = new User();
        List<Role> roleList = visibleRoles();

        user.setEnabled(true);
        user.setAccountNonLocked(true);
        user.setFailedAttempt(0);

        model.addAttribute("user", user);
        model.addAttribute("roleList", roleList);
        model.addAttribute("pageTitle", pageTitle);
        return "users/user_form";
    }

    @PostMapping("/save")
    @Transactional
    public String saveUser(
            @ModelAttribute User user,
            RedirectAttributes redirectAttributes,
            @RequestParam(value = "image", required = false) MultipartFile multipartFile
    ) throws PaykeshoError {
        try {
            User existingUser = null;

            // Handle user edit scenario
            if (user.getId() != null) {
                existingUser = userService.getUserById(user.getId());
                if (existingUser == null) {
                    throw new PaykeshoError("User not found");
                }
                if (existingUser.hasRole("SuperAdmin") && !isCurrentUserSuperAdmin()) {
                    redirectAttributes.addFlashAttribute(Constants.ERROR,
                            "Only a SuperAdmin can modify another SuperAdmin account.");
                    return "redirect:/users";
                }
                // An empty password means preserve the existing password. UserService handles that safely.
                if (user.getPassword() == null) {
                    user.setPassword("");
                }
            }

            if (!isCurrentUserSuperAdmin() && includesSuperAdminRole(user)) {
                redirectAttributes.addFlashAttribute(Constants.ERROR,
                        "Only a SuperAdmin can assign the SuperAdmin role.");
                return "redirect:/users";
            }

            // Handle image upload (if provided)
            if (multipartFile != null && !multipartFile.isEmpty()) {
                // String originalFileName = StringUtils.cleanPath(Objects.requireNonNull(multipartFile.getOriginalFilename())); // Unused variable

                if (!isValidImageType(multipartFile)) {
                    throw new PaykeshoError("Invalid image type uploaded");
                }

                FileUploadResponse uploadResponse = fileUploadService.uploadFile(
                        multipartFile, FileType.photo, 1, "profile photo for " + user.getEmail());

                if (!uploadResponse.isStatus()) {
                    throw new PaykeshoError("File upload failed.");
                }

                user.setRemoteFileId(uploadResponse.getFileId());
                // Store the filename in the photos field
                user.setPhotos(uploadResponse.getFilePath());
                
                // Get the proper file URL for photo_path field
                FileAccessResponse fileAccessResponse = fileUploadService.getFileAccessDetails(uploadResponse.getFileId());
                if (fileAccessResponse != null && fileAccessResponse.getFileUrl() != null) {
                    user.setPhotoPath(fileAccessResponse.getFileUrl());
                } else {
                    // Fallback: use the file path if we can't get the full URL from service
                    user.setPhotoPath(uploadResponse.getFilePath());
                }
            } else if (existingUser != null) {
                // Preserve existing image if no new image is uploaded
                user.setRemoteFileId(existingUser.getRemoteFileId());
                user.setPhotos(existingUser.getPhotos());
                user.setPhotoPath(existingUser.getPhotoPath());
            } else {
                // No image provided for a new user
                user.setPhotos(null);
                user.setPhotoPath(null);
            }

            // Save the user
            userService.save(user);
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, "User Operation Successful: " + user.getEmail());

        } catch (PaykeshoError e) {
            redirectAttributes.addFlashAttribute(Constants.ERROR, "Error saving user: " + e.getMessage());
            return "redirect:/users";
        }

        return getRedirectURLtoAffectedUser(user);
    }

    private List<Role> visibleRoles() {
        return userService.listRoles().stream()
                .filter(role -> isCurrentUserSuperAdmin() || !"SuperAdmin".equalsIgnoreCase(role.getName()))
                .collect(Collectors.toList());
    }

    private boolean isCurrentUserSuperAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "SuperAdmin".equalsIgnoreCase(authority.getAuthority()));
    }

    private boolean includesSuperAdminRole(User user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> role != null && "SuperAdmin".equalsIgnoreCase(role.getName()));
    }

    private boolean isValidImageType(MultipartFile file) {
        String contentType = file.getContentType();
        return contentType != null && (contentType.equals("image/jpeg") || contentType.equals("image/png"));
    }

    private String getRedirectURLtoAffectedUser(User user) throws PaykeshoError {
        if (user == null) {
            throw new PaykeshoError("no user provided");
        }
        // String firstPartOfEmail = user.getEmail().split("@")[0]; // Unused variable
        return Constants.REDIRECT_TO_USERS;
    }

    @GetMapping("/edit/{uuid}")
    public String editUser(@PathVariable(name = "uuid") String uuid, RedirectAttributes redirectAttributes, Model model) throws PaykeshoError {
        if (uuid == null || uuid.trim().isEmpty()) {
            return Constants.REDIRECT_TO_USERS;
        }
        String pageTitle = "Edit User";

        try {
            User user = userService.getUserByUuid(uuid);
            if (user.hasRole("SuperAdmin") && !isCurrentUserSuperAdmin()) {
                redirectAttributes.addFlashAttribute(Constants.ERROR,
                        "Only a SuperAdmin can modify another SuperAdmin account.");
                return Constants.REDIRECT_TO_USERS;
            }
            List<Role> roleList = visibleRoles();

            model.addAttribute("user", user);
            model.addAttribute("roleList", roleList);
            model.addAttribute("pageTitle", pageTitle);

            return "users/user_form";
        } catch (PaykeshoError paykeshoError) {
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, paykeshoError.getMessage());
            return Constants.REDIRECT_TO_USERS;
        }

    }

    @GetMapping("/{uuid}/enabled/{status}")
    public String updateUserEnabledStatus(@PathVariable(name = "uuid") String uuid, @PathVariable(name = "status") boolean enabled, RedirectAttributes redirectAttributes, Model model) throws PaykeshoError {

        if (uuid == null || uuid.trim().isEmpty()) {
            throw new PaykeshoError("Invalid UUID parameter");
        }

        try {
            User user = userService.getUserByUuid(uuid);
            if (user.hasRole("SuperAdmin") && !isCurrentUserSuperAdmin()) {
                redirectAttributes.addFlashAttribute(Constants.ERROR,
                        "Only a SuperAdmin can change another SuperAdmin account's status.");
                return Constants.REDIRECT_TO_USERS;
            }
            userService.updateUserStatusByUuid(uuid, enabled);
            String status = enabled ? "enabled" : "has been disabled";
            String operationMSG = user.getFirstName() + " has been " + status;
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, operationMSG);
        } catch (PaykeshoError paykeshoError) {
            redirectAttributes.addFlashAttribute(Constants.MESSAGE, paykeshoError.getMessage());
        }
        return Constants.REDIRECT_TO_USERS;

    }

    @GetMapping("/details/{uuid}")
    public String viewUserDetails(@PathVariable("uuid") String uuid, Model model, RedirectAttributes redirectAttributes) throws PaykeshoError {

        User user = userService.getUserByUuid(uuid);
        model.addAttribute("user", user);
        return "users/user_details_modal";

    }

    @GetMapping("/export/{format}")
    public void exportUsersByFormat(@PathVariable(name = "format") String format, HttpServletResponse response) throws PaykeshoError, IOException {
        switch (format) {
            case "csv":
                exportToCSV(response);
                break;
            case "excel":
                exportToExcel(response);
                break;
            case "pdf":
                exportToPDF(response);
                break;
            default:
                throw new PaykeshoError("no format provided");
        }
    }

    public void exportToCSV(HttpServletResponse response) throws IOException {
        List<User> userList = userService.listAll();
        UserCSVExporter exporter = new UserCSVExporter();
        exporter.export(userList, response);
    }

    public void exportToExcel(HttpServletResponse response) throws IOException {
        List<User> userList = userService.listAll();
        UserExcelExporter exporter = new UserExcelExporter();
        exporter.export(userList, response);
    }

    public void exportToPDF(HttpServletResponse response) throws IOException {
        List<User> userList = userService.listAll();
        UserPDFExporter exporter = new UserPDFExporter();
        exporter.export(userList, response);
    }

}
