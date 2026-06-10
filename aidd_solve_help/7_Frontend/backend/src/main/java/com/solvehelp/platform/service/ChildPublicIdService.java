package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class ChildPublicIdService {

    private static final String PREFIX = "ND-";
    private static final String ALPHANUM = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;

    @Transactional
    public String ensureForUser(User user) {
        if (user == null || !ChildProfilePolicy.isChildAccount(user)) {
            return user != null && user.getChildPublicId() != null ? user.getChildPublicId() : "";
        }
        if (user.getChildPublicId() != null && !user.getChildPublicId().isBlank()) {
            return user.getChildPublicId();
        }
        for (int attempt = 0; attempt < 30; attempt++) {
            String id = generateId();
            if (userRepository.findByChildPublicId(id).isEmpty()) {
                user.setChildPublicId(id);
                userRepository.save(user);
                return id;
            }
        }
        throw new IllegalStateException("Не удалось сгенерировать детский ID");
    }

    private static String generateId() {
        StringBuilder sb = new StringBuilder(PREFIX);
        for (int i = 0; i < 6; i++) {
            sb.append(ALPHANUM.charAt(RANDOM.nextInt(ALPHANUM.length())));
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }
}
