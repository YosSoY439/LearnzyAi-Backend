package th.ac.mju.itsci.learnzy.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.CourseDocument;
import th.ac.mju.itsci.learnzy.entity.MaterialLicense;
import th.ac.mju.itsci.learnzy.entity.SharedMaterialListing;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.CourseDocumentRepository;
import th.ac.mju.itsci.learnzy.repository.MaterialLicenseRepository;
import th.ac.mju.itsci.learnzy.repository.SharedMaterialListingRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;
import th.ac.mju.itsci.learnzy.service.PdfWatermarkUtil;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/teacher/marketplace")
public class MaterialMarketplaceController {

    public static final int MIN_PRICE_THB = 9;
    public static final int MAX_PRICE_THB = 15;
    public static final int DEFAULT_PRICE_THB = 12;
    public static final int LICENSE_DURATION_DAYS = 180;

    private final SharedMaterialListingRepository listingRepository;
    private final MaterialLicenseRepository licenseRepository;
    private final CourseDocumentRepository documentRepository;
    private final ClassroomRepository classroomRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final AuthService authService;

    @Autowired
    public MaterialMarketplaceController(SharedMaterialListingRepository listingRepository,
                                         MaterialLicenseRepository licenseRepository,
                                         CourseDocumentRepository documentRepository,
                                         ClassroomRepository classroomRepository,
                                         ClassroomStudentRepository classroomStudentRepository,
                                         AuthService authService) {
        this.listingRepository = listingRepository;
        this.licenseRepository = licenseRepository;
        this.documentRepository = documentRepository;
        this.classroomRepository = classroomRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.authService = authService;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Map<String, Object> getMarketplace(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        LocalDateTime now = LocalDateTime.now();

        List<SharedMaterialListing> activeListings = listingRepository.findByActiveTrueOrderByCreatedAtDesc();
        List<SharedMaterialListing> myListings = listingRepository.findByOwnerTeacherIdOrderByCreatedAtDesc(caller.getId());
        List<MaterialLicense> myLicenses = licenseRepository.findByLesseeTeacherIdOrderByGrantedAtDesc(caller.getId());

        List<Long> myListingIds = myListings.stream().map(SharedMaterialListing::getId).toList();
        int totalTeacherEarningsThb = myListingIds.isEmpty()
                ? 0
                : licenseRepository.findByListingIdIn(myListingIds).stream()
                        .filter(MaterialLicense::isActive)
                        .mapToInt(MaterialLicense::getTeacherShareThb)
                        .sum();

        Set<Long> referencedListingIds = myLicenses.stream()
                .map(MaterialLicense::getListingId)
                .collect(Collectors.toSet());
        Map<Long, SharedMaterialListing> listingById = referencedListingIds.isEmpty()
                ? Map.of()
                : listingRepository.findAllById(referencedListingIds).stream()
                        .collect(Collectors.toMap(SharedMaterialListing::getId, l -> l, (a, b) -> a));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("listings", activeListings.stream().map(MaterialMarketplaceController::toListingView).toList());
        response.put("myListings", myListings.stream().map(MaterialMarketplaceController::toListingView).toList());
        response.put("myLicenses", myLicenses.stream()
                .map(lic -> toLicenseView(lic, listingById.get(lic.getListingId()), now))
                .toList());
        response.put("totalTeacherEarningsThb", totalTeacherEarningsThb);
        return response;
    }

    @PostMapping("/publish")
    @Transactional
    public ListingView publishMaterial(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) PublishMaterialRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || request.documentId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุเอกสารที่ต้องการเผยแพร่");
        }
        int price = request.pricePerStudentThb() == null ? DEFAULT_PRICE_THB : request.pricePerStudentThb();
        if (price < MIN_PRICE_THB || price > MAX_PRICE_THB) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ราคาต่อนักเรียนต้องอยู่ระหว่าง " + MIN_PRICE_THB + " ถึง " + MAX_PRICE_THB + " บาท");
        }

        CourseDocument document = documentRepository.findWithClassroomById(request.documentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบเอกสาร"));
        Classroom sourceRoom = document.getClassroom();
        authService.verifyClassroomAccess(caller, sourceRoom);

        if (listingRepository.findFirstByDocumentIdAndActiveTrue(document.getId()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "เอกสารนี้ถูกเผยแพร่ในตลาดสื่อการสอนแล้ว");
        }

        String rawTitle = (request.title() == null || request.title().isBlank())
                ? (document.getFileName() == null ? "สื่อการสอน" : document.getFileName())
                : request.title().trim();
        String title = rawTitle.length() > 200 ? rawTitle.substring(0, 200) : rawTitle;

        String ownerName = authService.formatNameWithPrefix(caller);
        if (ownerName.isBlank()) {
            ownerName = caller.getUsername();
        }
        if (ownerName.length() > 120) {
            ownerName = ownerName.substring(0, 120);
        }

        SharedMaterialListing listing = new SharedMaterialListing();
        listing.setDocumentId(document.getId());
        listing.setSourceClassroomId(sourceRoom != null ? sourceRoom.getId() : null);
        listing.setOwnerTeacherId(sourceRoom != null && sourceRoom.getOwnerTeacherId() != null
                ? sourceRoom.getOwnerTeacherId() : caller.getId());
        listing.setOwnerTeacherName(ownerName);
        listing.setTitle(title);
        listing.setSubjectName(sourceRoom != null && sourceRoom.getSubjectName() != null ? sourceRoom.getSubjectName() : "");
        listing.setGradeLevel(sourceRoom != null && sourceRoom.getGradeLevel() != null ? sourceRoom.getGradeLevel() : "");
        listing.setDescription(request.description() == null ? "" : request.description().trim());
        listing.setPricePerStudentThb(price);
        listing.setActive(true);
        listing.setCreatedAt(LocalDateTime.now());

        return toListingView(listingRepository.save(listing));
    }

    @DeleteMapping("/listings/{listingId}")
    @Transactional
    public Map<String, Object> deactivateListing(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("listingId") Long listingId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        SharedMaterialListing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายการสื่อการสอน"));

        if (!"ADMIN".equalsIgnoreCase(caller.getRole())
                && (listing.getOwnerTeacherId() == null || !listing.getOwnerTeacherId().equals(caller.getId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์ลบรายการสื่อการสอนของครูท่านอื่น");
        }
        listing.setActive(false);
        listingRepository.save(listing);
        return Map.of("deleted", true, "listingId", listingId, "active", false);
    }

    @PostMapping("/rent")
    @Transactional
    public LicenseView rentMaterial(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestBody(required = false) RentMaterialRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || request.listingId() == null || request.targetClassroomId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุสื่อการสอนและห้องเรียนปลายทาง");
        }

        SharedMaterialListing listing = listingRepository.findById(request.listingId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายการสื่อการสอน"));
        if (!listing.isActive()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "สื่อการสอนนี้ปิดการเผยแพร่แล้ว");
        }

        Classroom targetClassroom = classroomRepository.findById(request.targetClassroomId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียนปลายทาง"));
        authService.verifyClassroomAccess(caller, targetClassroom);

        int enrolledCount = classroomStudentRepository
                .findByClassroomIdOrderByEnrolledAtDesc(targetClassroom.getId()).size();
        int effectiveCount = Math.max(1, enrolledCount);
        int price = listing.getPricePerStudentThb();
        int totalFeeThb = price * effectiveCount;
        int teacherShareThb = (int) Math.round(totalFeeThb * 0.75);
        int platformFeeThb = totalFeeThb - teacherShareThb;
        LocalDateTime now = LocalDateTime.now();

        MaterialLicense license = new MaterialLicense();
        license.setListingId(listing.getId());
        license.setDocumentId(listing.getDocumentId());
        license.setLesseeTeacherId(caller.getId());
        license.setTargetClassroomId(targetClassroom.getId());
        license.setEnrolledStudentCount(effectiveCount);
        license.setPricePerStudentThb(price);
        license.setTotalFeeThb(totalFeeThb);
        license.setTeacherShareThb(teacherShareThb);
        license.setPlatformFeeThb(platformFeeThb);
        license.setGrantedAt(now);
        license.setExpiresAt(now.plusDays(LICENSE_DURATION_DAYS));
        license.setActive(true);

        return toLicenseView(licenseRepository.save(license), listing, now);
    }

    @GetMapping("/licenses/{licenseId}/view")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> viewLicensedPdf(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("licenseId") Long licenseId) {
        UserAccount caller = authService.requireUser(authHeader, "STUDENT", "TEACHER", "ADMIN");
        MaterialLicense license = licenseRepository.findById(licenseId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบใบอนุญาตสื่อการสอน"));

        verifyLicenseReader(caller, license);

        LocalDateTime now = LocalDateTime.now();
        if (license.isExpiredAt(now)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ใบอนุญาตใช้งานสื่อการสอนนี้หมดอายุหรือถูกยกเลิกแล้ว");
        }

        CourseDocument document = documentRepository.findById(license.getDocumentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบไฟล์เอกสารต้นฉบับ"));

        String watermarkLabel = "Room#" + license.getTargetClassroomId()
                + " Lic#" + license.getId()
                + " User#" + caller.getId();
        byte[] stampedBytes = PdfWatermarkUtil.stampWatermark(document.getFileData(), watermarkLabel);

        String fileName = (document.getFileName() == null || document.getFileName().isBlank())
                ? "licensed-material.pdf" : document.getFileName();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CACHE_CONTROL, "no-store, private")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .body(stampedBytes);
    }

    private void verifyLicenseReader(UserAccount caller, MaterialLicense license) {
        if ("STUDENT".equalsIgnoreCase(caller.getRole())) {
            if (!classroomStudentRepository.existsByClassroomIdAndStudentId(license.getTargetClassroomId(), caller.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่ได้ลงทะเบียนในห้องเรียนที่เช่าสื่อนี้");
            }
            return;
        }
        if ("ADMIN".equalsIgnoreCase(caller.getRole())) {
            return;
        }
        Classroom targetRoom = classroomRepository.findById(license.getTargetClassroomId()).orElse(null);
        if (targetRoom != null) {
            authService.verifyClassroomAccess(caller, targetRoom);
        } else if (!caller.getId().equals(license.getLesseeTeacherId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "คุณไม่มีสิทธิ์เข้าถึงใบอนุญาตสื่อการสอนนี้");
        }
    }

    private static ListingView toListingView(SharedMaterialListing l) {
        return new ListingView(
                l.getId(),
                l.getDocumentId(),
                l.getSourceClassroomId(),
                l.getOwnerTeacherId(),
                l.getOwnerTeacherName(),
                l.getTitle(),
                l.getSubjectName(),
                l.getGradeLevel(),
                l.getDescription(),
                l.getPricePerStudentThb(),
                l.isActive(),
                l.getCreatedAt()
        );
    }

    private static LicenseView toLicenseView(MaterialLicense lic, SharedMaterialListing listing, LocalDateTime now) {
        return new LicenseView(
                lic.getId(),
                lic.getListingId(),
                lic.getDocumentId(),
                listing == null ? "" : listing.getTitle(),
                listing == null ? "" : listing.getSubjectName(),
                listing == null ? "" : listing.getOwnerTeacherName(),
                lic.getLesseeTeacherId(),
                lic.getTargetClassroomId(),
                lic.getEnrolledStudentCount(),
                lic.getPricePerStudentThb(),
                lic.getTotalFeeThb(),
                lic.getTeacherShareThb(),
                lic.getPlatformFeeThb(),
                lic.getGrantedAt(),
                lic.getExpiresAt(),
                lic.isActive(),
                lic.isExpiredAt(now)
        );
    }

    public record PublishMaterialRequest(Long documentId, String title, String description, Integer pricePerStudentThb) {}

    public record RentMaterialRequest(Long listingId, Long targetClassroomId) {}

    public record ListingView(
            Long id,
            Long documentId,
            Long sourceClassroomId,
            Long ownerTeacherId,
            String ownerTeacherName,
            String title,
            String subjectName,
            String gradeLevel,
            String description,
            int pricePerStudentThb,
            boolean active,
            LocalDateTime createdAt) {}

    public record LicenseView(
            Long id,
            Long listingId,
            Long documentId,
            String title,
            String subjectName,
            String ownerTeacherName,
            Long lesseeTeacherId,
            Long targetClassroomId,
            int enrolledStudentCount,
            int pricePerStudentThb,
            int totalFeeThb,
            int teacherShareThb,
            int platformFeeThb,
            LocalDateTime grantedAt,
            LocalDateTime expiresAt,
            boolean active,
            boolean expired) {}
}
