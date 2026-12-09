package com.minibanking.auth.config;

import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.auth.repository.UserRepository;
import com.minibanking.common.enums.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AuthDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AuthDataInitializer.class);

    public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID CUSTOMER1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public static final UUID CUSTOMER2_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);

    public AuthDataInitializer(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedIfMissing(ADMIN_ID, "admin", "Admin@123", "Quản Trị Viên Hệ Thống", "admin@minibanking.local",
                Role.ADMIN, "JBSWY3DPEHPK3PXP");
        seedIfMissing(CUSTOMER1_ID, "customer1", "Customer@123", "Nguyễn Văn An", "an.nguyen@minibanking.local",
                Role.CUSTOMER, "JBSWY3DPEHPK3PXQ");
        seedIfMissing(CUSTOMER2_ID, "customer2", "Customer@123", "Trần Thị Bình", "binh.tran@minibanking.local",
                Role.CUSTOMER, "JBSWY3DPEHPK3PXR");
    }

    private void seedIfMissing(UUID id, String username, String rawPassword, String fullName,
                               String email, Role role, String totpSecret) {
        if (!userRepository.existsByUsernameIgnoreCase(username)) {
            User user = User.builder()
                    .id(id)
                    .username(username)
                    .passwordHash(encoder.encode(rawPassword))
                    .fullName(fullName)
                    .email(email)
                    .role(role)
                    .status(UserStatus.ACTIVE)
                    .totpSecret(totpSecret)
                    .totpEnabled(true)
                    .build();
            userRepository.save(user);
            log.info("Seeded default user '{}' with role {}", username, role);
        }
    }
}
