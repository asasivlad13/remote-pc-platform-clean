
package com.remote.pc.service;

import com.remote.auth.service.DeviceCredentialService;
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
import java.util.UUID;

@Service
public class PcService {

    private final PcRepository pcRepository;
    private final UserRepository userRepository;
    private final DeviceCredentialService deviceCredentialService;

    public PcService(
            PcRepository pcRepository,
            UserRepository userRepository,
            DeviceCredentialService deviceCredentialService
    ) {
        this.pcRepository = pcRepository;
        this.userRepository = userRepository;
        this.deviceCredentialService = deviceCredentialService;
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
        Pc pc = requireOwnedPc(pcId, username);

        return toDetailsResponse(pc);
    }

    @Transactional
    public PcResponseDto renamePcForDevice(
            UUID installationId,
            String credential,
            String newName
    ) {
        DeviceCredentialService.AuthenticatedDevice device =
                deviceCredentialService.authenticate(
                        installationId,
                        credential
                ).orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid device credential"
                ));

        Pc pc = pcRepository.findById(device.pcId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "PC not found"
                ));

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

    Pc requireOwnedPc(Long pcId, String username) {
        return pcRepository.findByIdAndUser_Email(pcId, username)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "ПК не найден"
                ));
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
