package com.yimu.aps.auth;

import com.yimu.aps.auth.UserAdminService.CreateUserRequest;
import com.yimu.aps.auth.UserAdminService.ResetPasswordRequest;
import com.yimu.aps.auth.UserAdminService.UpdateUserRequest;
import com.yimu.aps.auth.UserAdminService.UserView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class UserAdminController {
    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    public List<UserView> users() {
        return userAdminService.users();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserView create(@Valid @RequestBody CreateUserRequest request) {
        return userAdminService.create(request);
    }

    @PutMapping("/{id}")
    public UserView update(@PathVariable long id,
                           @Valid @RequestBody UpdateUserRequest request) {
        return userAdminService.update(id, request);
    }

    @PostMapping("/{id}/reset-password")
    public Map<String, Boolean> resetPassword(@PathVariable long id,
                                              @Valid @RequestBody ResetPasswordRequest request) {
        return userAdminService.resetPassword(id, request);
    }
}
