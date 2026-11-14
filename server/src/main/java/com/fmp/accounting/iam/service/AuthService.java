package com.fmp.accounting.iam.service;

import com.fmp.accounting.iam.domain.AppUser;
import com.fmp.accounting.iam.domain.LoginUser;
import com.fmp.accounting.iam.infra.AppUserMapper;
import com.fmp.accounting.iam.infra.AppUserRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 登录与会话服务（P1-03-a）。
 *
 * <p>职责：
 * <ul>
 *   <li>按用户名加载用户，交给 Spring Security 做 BCrypt 校验（{@link UserDetailsService}）；</li>
 *   <li>登录成功后生成 {@link LoginUser} 会话快照（不含任何凭据）。</li>
 * </ul>
 *
 * <p>红线 10：日志只记录用户名与结果，绝不记录密码、哈希或会话 ID。
 */
@Service
public class AuthService implements UserDetailsService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AppUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public AuthService(AppUserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /** 供 Spring Security 的 DaoAuthenticationProvider 调用，仅返回哈希用于 BCrypt 比对。 */
    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser user = loadByUsername(username);
        if (user == null || !user.enabled()) {
            // 统一按"用户名或密码错误"处理，避免用户枚举
            throw new UsernameNotFoundException("用户名或密码错误");
        }
        return User.withUsername(user.username())
                .password(user.passwordHash())
                .authorities(user.roleCodes().toArray(new String[0]))
                .build();
    }

    /**
     * 显式校验用户名/密码（登录端点使用）。失败抛 {@link BadCredentialsException}。
     */
    public LoginUser authenticate(String username, String rawPassword) {
        AppUser user = loadByUsername(username);
        if (user == null || !user.enabled()
                || !passwordEncoder.matches(rawPassword, user.passwordHash())) {
            log.info("登录失败: username={}", username);
            throw new BadCredentialsException("用户名或密码错误");
        }
        log.info("登录成功: username={}, roles={}", username, user.roleCodes());
        return new LoginUser(user.id(), user.username(), user.displayName(), user.roleCodes());
    }

    private AppUser loadByUsername(String username) {
        AppUserRow row = userMapper.findRowByUsername(username);
        if (row == null) {
            return null;
        }
        List<String> roles = userMapper.findRoleCodes(row.id());
        return new AppUser(row.id(), row.username(), row.passwordHash(), row.displayName(),
                Boolean.TRUE.equals(row.enabled()), row.version(), row.createdAt(), row.updatedAt(), roles);
    }
}
