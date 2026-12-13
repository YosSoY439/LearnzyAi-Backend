package th.ac.mju.itsci.learnzy.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class AuthService {

    private static final String DEFAULT_DEV_SECRET = "learnzy-mju-gendi-dev-secret-2026";
    private static final int PBKDF2_ITERATIONS = 65_536;
    private static final int PBKDF2_KEY_BITS = 256;
    private static final long TOKEN_TTL_SECONDS = 7 * 24 * 3600L;
    private static final Set<String> VALID_ROLES = Set.of("STUDENT", "TEACHER", "ADMIN");

    private final UserAccountRepository userRepository;
    private final ObjectMapper objectMapper;
    private final Environment environment;
    private final SecureRandom secureRandom = new SecureRandom();

    @Value("${learnzy.auth.secret:learnzy-mju-gendi-dev-secret-2026}")
    private String authSecret = DEFAULT_DEV_SECRET;

    @Value("${learnzy.admin.seed.username:admin1}")
    private String initialAdminUsername = "admin1";

    @Value("${learnzy.admin.seed.password:1234}")
    private String initialAdminPassword = "1234";

    @Value("${learnzy.admin.seed.school:โรงเรียนสาธิต Learnzy}")
    private String initialAdminSchool = "โรงเรียนสาธิต Learnzy";

    @Autowired
    public AuthService(UserAccountRepository userRepository,
            ObjectMapper objectMapper,
            Environment environment) {
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
        this.environment = environment;
    }

    public AuthService(UserAccountRepository userRepository,
            ObjectMapper objectMapper) {
        this(userRepository, objectMapper, null);
    }

    @PostConstruct
    public void seedDefaults() {
        boolean isProd = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        if (isProd) {
            if (authSecret == null || authSecret.isBlank() || authSecret.length() < 32
                    || DEFAULT_DEV_SECRET.equals(authSecret)) {
                throw new IllegalStateException("LEARNZY_AUTH_SECRET must be set to a strong >=32-char secret in prod");
            }
            if (initialAdminPassword == null || initialAdminPassword.isBlank()
                    || initialAdminPassword.trim().length() < 8
                    || "1234".equals(initialAdminPassword.trim())) {
                throw new IllegalStateException("LEARNZY_ADMIN_PASSWORD must be set to a strong >=8-char password in prod");
            }
        }
        String adminUser = initialAdminUsername == null || initialAdminUsername.isBlank()
                ? "admin1" : initialAdminUsername.trim().toLowerCase();
        String adminPass = initialAdminPassword == null || initialAdminPassword.isBlank()
                ? "1234" : initialAdminPassword;
        String adminSchool = initialAdminSchool == null || initialAdminSchool.isBlank()
                ? "โรงเรียนสาธิต Learnzy" : initialAdminSchool.trim();
        seedAccount(adminUser, adminPass, "ผู้บริหารโรงเรียน", "ADMIN", "", "", adminSchool);
    }

    private void seedAccount(String username, String rawPassword, String displayName,
            String role, String gradeLevel, String interests, String schoolName) {
        if (userRepository.existsByUsername(username))
            return;
        UserAccount user = new UserAccount();
        user.setUsername(username);
        user.setPasswordHash(hashPassword(rawPassword));
        user.setDisplayName(displayName);
        user.setRole(role);
        user.setGradeLevel(gradeLevel);
        user.setInterests(interests);
        user.setSchoolName(schoolName);
        userRepository.save(user);
    }

    public AuthResult register(String username, String rawPassword, String displayName,
            String role, String gradeLevel, String interests, String schoolName) {
        if (username == null || username.isBlank() || username.trim().length() < 3 || username.trim().length() > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อผู้ใช้ต้องมี 3-60 ตัวอักษร");
        }
        String cleanUsername = username.trim().toLowerCase();
        if (!cleanUsername.matches("^[a-z0-9._-]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ชื่อผู้ใช้ใช้ได้เฉพาะตัวอักษรภาษาอังกฤษ ตัวเลข . _ -");
        }
        if (rawPassword == null || rawPassword.length() < 4 || rawPassword.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "รหัสผ่านต้องมีอย่างน้อย 4 ตัวอักษร");
        }
        if (displayName == null || displayName.isBlank() || displayName.trim().length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อที่แสดง");
        }
        String cleanRole = role == null ? "STUDENT" : role.trim().toUpperCase();
        if (!VALID_ROLES.contains(cleanRole)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "บทบาทต้องเป็น STUDENT, TEACHER หรือ ADMIN");
        }
        if (userRepository.existsByUsername(cleanUsername)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ชื่อผู้ใช้นี้ถูกใช้งานแล้ว");
        }

        UserAccount account = new UserAccount();
        account.setUsername(cleanUsername);
        account.setPasswordHash(hashPassword(rawPassword));
        account.setDisplayName(displayName.trim());
        account.setRole(cleanRole);
        account.setGradeLevel(gradeLevel == null ? "ม.5" : gradeLevel.trim());
        account.setInterests(interests == null ? "" : interests.trim());
        account.setSchoolName(schoolName == null ? "" : schoolName.trim());
        UserAccount saved = userRepository.save(account);
        return new AuthResult(issueToken(saved), toView(saved));
    }

    public AuthResult login(String username, String rawPassword) {
        if (username == null || username.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกชื่อผู้ใช้และรหัสผ่าน");
        }
        UserAccount account = userRepository.findByUsername(username.trim().toLowerCase())
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ชื่อผู้ใช้หรือรหัสผ่านไม่ถูกต้อง"));
        if (account.isPasswordless() || account.getPasswordHash() == null || account.getPasswordHash().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ชื่อผู้ใช้หรือรหัสผ่านไม่ถูกต้อง");
        }
        if (!verifyPassword(rawPassword, account.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ชื่อผู้ใช้หรือรหัสผ่านไม่ถูกต้อง");
        }
        return new AuthResult(issueToken(account), toView(account));
    }

    public UserAccount createPasswordlessStudent(String displayName, String studentCode,
            String gradeLevel, String interests, String schoolName) {
        if (displayName == null || displayName.isBlank() || displayName.trim().length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุชื่อนักเรียน");
        }
        String cleanCode = studentCode == null ? "" : studentCode.trim();
        if (!cleanCode.isBlank() && !cleanCode.matches("^\\d{5}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุ PIN เป็นตัวเลข 5 หลัก (หรือเว้นว่าง)");
        }
        // shortcut: app-level uniqueness on studentCode (no DB unique constraint so legacy rows with blank/duplicate codes never break migration)
        if (!cleanCode.isBlank() && !userRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", cleanCode).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PIN " + cleanCode + " ถูกใช้งานแล้ว กรุณาใช้ PIN อื่น");
        }
        String candidateUsername = cleanCode.toLowerCase().replaceAll("[^a-z0-9._-]", "");
        if (candidateUsername.length() < 3 || userRepository.existsByUsername(candidateUsername)) {
            candidateUsername = "stu_" + Long.toString(System.currentTimeMillis(), 36)
                    + "_" + Integer.toString(secureRandom.nextInt(900) + 100);
        }
        UserAccount account = new UserAccount();
        account.setUsername(candidateUsername);
        account.setPasswordHash("");
        account.setPasswordless(true);
        account.setStudentCode(cleanCode.isBlank() ? null : cleanCode);
        account.setDisplayName(displayName.trim());
        account.setRole("STUDENT");
        account.setGradeLevel(gradeLevel == null || gradeLevel.isBlank() ? "ม.5" : gradeLevel.trim());
        account.setInterests(interests == null ? "" : interests.trim());
        account.setSchoolName(schoolName == null ? "" : schoolName.trim());
        return userRepository.save(account);
    }

    public AuthResult enterAsStudent(Long studentId) {
        return enterAsStudent(studentId, null, false);
    }

    public AuthResult enterAsStudent(Long studentId, String providedCode, boolean enforceCode) {
        if (studentId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกนักเรียน");
        }
        UserAccount student = userRepository.findById(studentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบบัญชีนักเรียน"));
        if (!"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "เข้าใช้งานแบบไม่ใช้รหัสผ่านได้เฉพาะบัญชีนักเรียนเท่านั้น");
        }
        String expectedCode = student.getStudentCode() == null ? "" : student.getStudentCode().trim();
        if (enforceCode && !expectedCode.isBlank()) {
            String supplied = providedCode == null ? "" : providedCode.trim();
            if (!expectedCode.equalsIgnoreCase(supplied)) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "รหัสนักเรียน / PIN ไม่ถูกต้อง กรุณาลองใหม่");
            }
        }
        return new AuthResult(issueToken(student), toView(student));
    }

    public AuthResult enterAsStudentByCode(String studentCode) {
        String clean = studentCode == null ? "" : studentCode.trim();
        if (clean.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกรหัสนักเรียน / PIN");
        }
        java.util.List<UserAccount> matches = userRepository.findByRoleAndStudentCodeIgnoreCase("STUDENT", clean);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบรหัสนักเรียนนี้ในระบบ");
        }
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "พบรหัสนักเรียนซ้ำกันในระบบ กรุณาเข้าสู่ระบบด้วยรหัสห้องเรียน 6 หลักแทน");
        }
        return new AuthResult(issueToken(matches.get(0)), toView(matches.get(0)));
    }

    public UserAccount updateProfile(UserAccount user, String titlePrefix, String displayName, String gradeLevel, String interests) {
        return updateProfile(user, titlePrefix, displayName, gradeLevel, interests, null);
    }

    public UserAccount updateProfile(UserAccount user, String titlePrefix, String displayName, String gradeLevel, String interests, String teacherPersona) {
        if (titlePrefix != null) {
            String cleanPrefix = titlePrefix.trim();
            user.setTitlePrefix(cleanPrefix.substring(0, Math.min(30, cleanPrefix.length())));
        }
        if (displayName != null && !displayName.isBlank()) {
            user.setDisplayName(displayName.trim().substring(0, Math.min(120, displayName.trim().length())));
        }
        if (gradeLevel != null && !gradeLevel.isBlank()) {
            user.setGradeLevel(gradeLevel.trim().substring(0, Math.min(40, gradeLevel.trim().length())));
        }
        if (interests != null) {
            user.setInterests(interests.trim().substring(0, Math.min(500, interests.trim().length())));
        }
        if (teacherPersona != null) {
            user.setTeacherPersona(teacherPersona.trim().substring(0, Math.min(500, teacherPersona.trim().length())));
        }
        return userRepository.save(user);
    }

    public String formatNameWithPrefix(UserAccount user) {
        if (user == null) return "";
        String prefix = user.getTitlePrefix() == null ? "" : user.getTitlePrefix().trim();
        String name = user.getDisplayName() == null ? "" : user.getDisplayName().trim();
        if (name.isBlank()) return prefix;
        if (prefix.isBlank()) return name;
        if (name.toLowerCase().startsWith(prefix.toLowerCase())) return name;
        return prefix + name;
    }

    public java.util.Map<Long, String> findTeacherDisplayNamesByUserIds(java.util.Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return java.util.Map.of();
        java.util.Map<Long, String> result = new java.util.HashMap<>();
        for (UserAccount u : userRepository.findAllById(userIds)) {
            String formatted = formatNameWithPrefix(u);
            if (formatted != null && !formatted.isBlank()) {
                result.put(u.getId(), formatted);
            }
        }
        return result;
    }

    public void revokeTokens(UserAccount user) {
        if (user == null) return;
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);
    }

    public String findTeacherDisplayNameByUserId(Long userId) {
        if (userId == null) return "";
        return userRepository.findById(userId)
                .map(this::formatNameWithPrefix)
                .filter(v -> v != null && !v.isBlank())
                .orElse("");
    }

    public String findTeacherPersonaByUserId(Long userId) {
        if (userId == null) return "";
        return userRepository.findById(userId)
                .map(UserAccount::getTeacherPersona)
                .map(String::trim)
                .filter(v -> !v.isBlank())
                .orElse("");
    }

    public UserAccount createTeacherAccount(String username, String rawPassword, String displayName, String schoolName) {
        AuthResult created = register(username, rawPassword, displayName, "TEACHER", "", "", schoolName);
        return userRepository.findById(created.user().id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "สร้างบัญชีครูไม่สำเร็จ"));
    }

    public void updatePassword(UserAccount user, String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 4 || rawPassword.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "รหัสผ่านใหม่ต้องมีอย่างน้อย 4 ตัวอักษร");
        }
        user.setPasswordHash(hashPassword(rawPassword));
        user.setPasswordless(false);
        user.setTokenVersion(user.getTokenVersion() + 1);
    }

    // ระบบโรงเรียนเดียว (Single-School Mode): บุคลากรและนักเรียนทุกคนอยู่ในโรงเรียนเดียวกัน
    public boolean isSameSchool(UserAccount caller, String targetSchool) {
        return caller != null;
    }

    public void verifySameSchool(UserAccount caller, String targetSchool) {
        if (caller == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบก่อนใช้งาน");
        }
    }

    // ตรวจสอบขอบเขตสิทธิ์การเข้าถึงห้องเรียน (fail-closed):
    // - ADMIN: เข้าถึงได้ทุกห้องเรียนในระบบ
    // - TEACHER: เข้าถึงได้เฉพาะห้องที่ตนเป็นเจ้าของ (ownerTeacherId == user.id)
    // - บทบาทอื่นทั้งหมด: ปฏิเสธสิทธิ์
    public void verifyClassroomAccess(UserAccount user, Classroom classroom) {
        if (user == null || classroom == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ไม่มีสิทธิ์เข้าถึงห้องเรียนนี้");
        }
        String role = user.getRole() == null ? "" : user.getRole().trim().toUpperCase();
        if ("ADMIN".equals(role)) {
            return;
        }
        if ("TEACHER".equals(role)) {
            if (classroom.getOwnerTeacherId() == null || !classroom.getOwnerTeacherId().equals(user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์จัดการห้องเรียนของครูท่านอื่น");
            }
            return;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "บัญชีนี้ไม่มีสิทธิ์จัดการห้องเรียน");
    }

    public Optional<UserAccount> resolveUser(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Optional.empty();
        }
        String token = authorizationHeader.substring(7).trim();
        String[] parts = token.split("\\.");
        if (parts.length != 2)
            return Optional.empty();
        try {
            String expectedSig = hmacSha256(parts[0]);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[1].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[0]);
            JsonNode payload = objectMapper.readTree(payloadBytes);
            long exp = payload.path("exp").asLong(0L);
            if (Instant.now().getEpochSecond() > exp)
                return Optional.empty();
            long userId = payload.path("uid").asLong(-1L);
            if (userId <= 0)
                return Optional.empty();
            int tokenVer = payload.path("ver").asInt(0);
            return userRepository.findById(userId)
                    .filter(u -> u.getTokenVersion() == tokenVer);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public UserAccount requireUser(String authorizationHeader, String... allowedRoles) {
        Optional<UserAccount> userOpt = resolveUser(authorizationHeader);
        if (userOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบก่อนใช้งาน");
        }
        UserAccount user = userOpt.get();
        if (allowedRoles != null && allowedRoles.length > 0) {
            boolean allowed = false;
            for (String role : allowedRoles) {
                if (role.equalsIgnoreCase(user.getRole())) {
                    allowed = true;
                    break;
                }
            }
            if (!allowed) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "บัญชีของคุณไม่มีสิทธิ์เข้าถึงส่วนนี้");
            }
        }
        return user;
    }

    public String validateAvatarData(String rawAvatarData) {
        String clean = rawAvatarData == null ? "" : rawAvatarData.trim();
        if (!clean.isEmpty()) {
            String lower = clean.toLowerCase();
            boolean validPrefix = lower.startsWith("data:image/png;base64,")
                    || lower.startsWith("data:image/jpeg;base64,")
                    || lower.startsWith("data:image/jpg;base64,")
                    || lower.startsWith("data:image/webp;base64,");
            if (!validPrefix) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "รองรับเฉพาะไฟล์รูปภาพ (JPG, PNG หรือ WebP)");
            }
            if (clean.length() > 450_000) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "รูปโปรไฟล์มีขนาดใหญ่เกินไป กรุณาใช้รูปที่เล็กลง");
            }
        }
        return clean;
    }

    public UserAccount updateAvatar(UserAccount user, String rawAvatarData) {
        user.setAvatarData(validateAvatarData(rawAvatarData));
        return userRepository.save(user);
    }

    public String findAvatarByUserId(Long userId) {
        if (userId == null) return "";
        return userRepository.findById(userId)
                .map(UserAccount::getAvatarData)
                .filter(v -> v != null && !v.isBlank())
                .orElse("");
    }

    public UserView toView(UserAccount user) {
        return new UserView(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getTitlePrefix() == null ? "" : user.getTitlePrefix(),
                user.getRole(), user.getGradeLevel(), user.getInterests(), user.getSchoolName(),
                user.getStudentCode() == null ? "" : user.getStudentCode(), user.isPasswordless(),
                user.getAvatarData() == null ? "" : user.getAvatarData(),
                user.getTeacherPersona() == null ? "" : user.getTeacherPersona());
    }

    private String issueToken(UserAccount user) {
        try {
            long exp = Instant.now().getEpochSecond() + TOKEN_TTL_SECONDS;
            String json = objectMapper.writeValueAsString(Map.of(
                    "uid", user.getId(),
                    "sub", user.getUsername(),
                    "role", user.getRole(),
                    "ver", user.getTokenVersion(),
                    "exp", exp));
            String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(json.getBytes(StandardCharsets.UTF_8));
            String sig = hmacSha256(payloadB64);
            return payloadB64 + "." + sig;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot issue auth token", e);
        }
    }

    private String hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(authSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private String hashPassword(String rawPassword) {
        try {
            byte[] salt = new byte[16];
            secureRandom.nextBytes(salt);
            byte[] hash = pbkdf2(rawPassword, salt);
            return Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot hash password", e);
        }
    }

    private boolean verifyPassword(String rawPassword, String stored) {
        if (stored == null || !stored.contains(":"))
            return false;
        try {
            String[] parts = stored.split(":", 2);
            byte[] salt = Base64.getDecoder().decode(parts[0]);
            byte[] expected = Base64.getDecoder().decode(parts[1]);
            byte[] actual = pbkdf2(rawPassword, salt);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    private byte[] pbkdf2(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    public record UserView(Long id, String username, String displayName, String titlePrefix, String role,
            String gradeLevel, String interests, String schoolName,
            String studentCode, boolean passwordless, String avatarData, String teacherPersona) {
    }

    public record AuthResult(String token, UserView user) {
    }
}
