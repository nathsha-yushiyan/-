package com.machining.aps.auth;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class AppUserDetailsService implements UserDetailsService {
    private final AppUserMapper userMapper;
    private final RbacService rbacService;

    public AppUserDetailsService(AppUserMapper userMapper, RbacService rbacService) {
        this.userMapper = userMapper;
        this.rbacService = rbacService;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser user = userMapper.findByUsername(username);
        if (user == null) {
            throw new UsernameNotFoundException("用户名或密码错误");
        }
        return new AppUserDetails(user, rbacService.load(user));
    }
}
