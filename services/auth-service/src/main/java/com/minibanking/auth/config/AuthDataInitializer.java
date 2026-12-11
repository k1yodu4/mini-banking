package com.minibanking.auth.config;

import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.auth.repository.UserRepository;
import com.minibanking.common.enums.Role;
import com.minibanking.common.security.TotpUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
public class AuthDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AuthDataInitializer.class);

    public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID APPROVER_ID = UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final UUID CUSTOMER1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public static final UUID CUSTOMER2_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    public static final UUID CUSTOMER1_PROFILE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    public static final UUID CUSTOMER2_PROFILE_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);

    public AuthDataInitializer(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedOrMigrate(ADMIN_ID, null, "admin", "Admin@123",
                "Quản Trị Viên Hệ Thống", "admin@minibanking.local", Role.ADMIN);
        seedOrMigrate(APPROVER_ID, null, "approver", "Admin@123",
                "Kiểm Soát Viên Phê Duyệt", "approver@minibanking.local", Role.ADMIN);
        seedOrMigrate(CUSTOMER1_ID, CUSTOMER1_PROFILE_ID, "customer1", "Customer@123",
                "Nguyễn Văn An", "an.nguyen@minibanking.local", Role.CUSTOMER);
        seedOrMigrate(CUSTOMER2_ID, CUSTOMER2_PROFILE_ID, "customer2", "Customer@123",
                "Trần Thị Bình", "binh.tran@minibanking.local", Role.CUSTOMER);
    }

    private void seedOrMigrate(UUID id, UUID customerId, String username, String rawPassword,
                               String fullName, String email, Role role) {
        Optional<User> existingOpt = userRepository.findByUsernameIgnoreCase(username);
        if (existingOpt.isEmpty()) {
            User user = User.builder()
                    .id(id)
                    .customerId(customerId)
                    .username(username)
                    .passwordHash(encoder.encode(rawPassword))
                    .fullName(fullName)
                    .email(email)
                    .role(role)
                    .status(UserStatus.ACTIVE)
                    .totpSecret(TotpUtil.generateBase32Secret())
                    .totpEnabled(false)
                    .totpSecretShown(false)
                    .totpConfirmedAt(null)
                    .totpResetRequested(false)
                    .build();
            userRepository.save(user);
            log.info("Seeded default user '{}' with role {}", username, role);
        } else {
            User existing = existingOpt.get();
            boolean dirty = false;
            if (customerId != null && existing.getCustomerId() == null) {
                existing.setCustomerId(customerId);
                dirty = true;
            }
            // Migrate legacy pre-seeded demo users that never went through real one-time TOTP confirmation
            if (existing.isTotpEnabled() && existing.getTotpConfirmedAt() == null) {
                existing.setTotpEnabled(false);
                existing.setTotpSecretShown(false);
                dirty = true;
            }
            if (dirty) {
                userRepository.save(existing);
                log.info("Migrated seeded user '{}' (linked customerId & one-time TOTP ready)", username);
            }
        }
    }
}
