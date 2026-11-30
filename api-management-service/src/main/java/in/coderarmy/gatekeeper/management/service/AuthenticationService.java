package in.coderarmy.gatekeeper.management.service;

import in.coderarmy.gatekeeper.management.dto.requestDto.LoginRequest;
import in.coderarmy.gatekeeper.management.dto.responseDto.LoginResponse;
import in.coderarmy.gatekeeper.management.entity.ManagementUser;
import in.coderarmy.gatekeeper.management.entity.Organization;
import in.coderarmy.gatekeeper.management.entity.OrganizationStatus;
import in.coderarmy.gatekeeper.management.exception.ApiException;
import in.coderarmy.gatekeeper.management.repository.ManagementUserRepository;
import in.coderarmy.gatekeeper.management.repository.OrganizationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class AuthenticationService {

    /** Role of the public demo token: may read one tenant's data, never change it. */
    public static final String DEMO_ROLE = "TENANT_VIEWER";

    private final ManagementUserRepository managementUserRepository;
    private final OrganizationRepository organizationRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final long expirationSeconds;
    private final String demoOrganizationSlug;

    public AuthenticationService(ManagementUserRepository managementUserRepository,
                                 OrganizationRepository organizationRepository,
                                 PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
                                 @Value("${security.jwt.expiration-seconds}") long expirationSeconds,
                                 @Value("${gatekeeper.demo-organization:}") String demoOrganizationSlug) {
        this.managementUserRepository = managementUserRepository;
        this.organizationRepository = organizationRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.expirationSeconds = expirationSeconds;
        this.demoOrganizationSlug = demoOrganizationSlug;
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {

        ManagementUser user = managementUserRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> invalidCredentials());

        if(!user.isEnabled() || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw invalidCredentials();
        }

        if(user.getOrganization() != null && user.getOrganization().getStatus() != OrganizationStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The organization is not active");
        }

        Long organizationId = user.getOrganization() == null ? null : user.getOrganization().getId();
        return issue(user.getUsername(), user.getRole().getName(), organizationId);
    }

    /**
     * One-click access for visitors (e.g. recruiters): a read-only token for the configured demo organization.
     * No password is involved because the token cannot change anything (see SecurityConfig).
     */
    @Transactional(readOnly = true)
    public LoginResponse demoLogin() {
        if(demoOrganizationSlug == null || demoOrganizationSlug.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "The demo is not enabled");
        }
        Organization organization = organizationRepository.findBySlugIgnoreCase(demoOrganizationSlug)
                .filter(found -> found.getStatus() == OrganizationStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "The demo is not available right now"));
        return issue("demo-viewer", DEMO_ROLE, organization.getId());
    }

    private LoginResponse issue(String username, String role, Long organizationId) {
        Instant issuedAt = Instant.now();

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("gatekeeper-api-management")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expirationSeconds))
                .subject(username)
                .claim("role", role);

        if(organizationId != null) {
            claims.claim("organizationId", organizationId);
        }

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims.build())).getTokenValue();

        return new LoginResponse(token, "Bearer", expirationSeconds, role, organizationId);
    }

    private RuntimeException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    }
}
