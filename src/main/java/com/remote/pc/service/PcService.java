
package com.remote.pc.service;

import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.pc.dto.PcDetailsResponse;
import com.remote.pc.dto.PcResponseDto;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class PcService {

    private final PcRepository pcRepository;
    private final UserRepository userRepository;

    public PcService(
            PcRepository pcRepository,
            UserRepository userRepository
    ) {
        this.pcRepository = pcRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<PcResponseDto> getMyPcs(String username) {
        User user = findUser(username);

        return pcRepository.findByUser(user)
                .stream()
                .map(this::toPcResponseDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public PcDetailsResponse getMyPcById(
            Long pcId,
            String username
    ) {
        User user = findUser(username);
        Pc pc = findOwnedPc(pcId, user);

        return toDetailsResponse(pc);
    }

    @Transactional
    public PcResponseDto renamePc(
            Long pcId,
            String username,
            String newName
    ) {
        User user = findUser(username);
        Pc pc = findOwnedPc(pcId, user);

        String normalizedName = normalizeName(newName);

        pc.setName(normalizedName);

        return toPcResponseDto(pcRepository.save(pc));
    }

    @Transactional
    public PcResponseDto renamePcForDevice(
            Long pcId,
            UUID installationId,
            Long userId,
            String newName
    ) {
        if (pcId == null
                || installationId == null
                || userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated device information is required"
            );
        }

        Pc pc = pcRepository.findByIdForUpdate(pcId)
                .orElseThrow(
                        () -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "PC not found"
                        )
                );

        if (!Objects.equals(
                pc.getInstallationId(),
                installationId
        )) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Installation does not match the authenticated device"
            );
        }

        if (pc.getUser() == null
                || !Objects.equals(
                pc.getUser().getId(),
                userId
        )) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "PC belongs to another user"
            );
        }

        pc.setName(normalizeName(newName));

        return toPcResponseDto(pcRepository.save(pc));
    }

    private String normalizeName(String newName) {
        if (newName == null || newName.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Computer name cannot be empty"
            );
        }

        String normalizedName = newName.trim();

        if (normalizedName.length() > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Computer name cannot exceed 100 characters"
            );
        }

        return normalizedName;
    }

    private Pc findOwnedPc(Long pcId, User user) {
        Pc pc = pcRepository.findById(pcId)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "ПК не найден"
                        )
                );

        if (pc.getUser() == null
                || !pc.getUser().getId().equals(user.getId())) {
            throw new IllegalArgumentException(
                    "Доступ запрещён"
            );
        }

        return pc;
    }

    private User findUser(String username) {
        return userRepository
                .findByUsername(username)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "Пользователь не найден"
                        )
                );
    }

    private PcResponseDto toPcResponseDto(Pc pc) {
        return new PcResponseDto(
                pc.getId(),
                pc.getName(),
                pc.getMacAddress(),
                pc.getStatus(),
                pc.getLastSeenAt()
        );
    }

    private PcDetailsResponse toDetailsResponse(Pc pc) {
        return new PcDetailsResponse(
                pc.getId(),
                pc.getName(),
                pc.getMacAddress(),
                pc.getStatus(),
                pc.getLastSeenAt(),
                pc.getScreenWidth() != null
                        ? pc.getScreenWidth()
                        : 1920,
                pc.getScreenHeight() != null
                        ? pc.getScreenHeight()
                        : 1080,
                pc.getWebrtcUrl(),
                pc.getStreamName()
        );
    }
}
