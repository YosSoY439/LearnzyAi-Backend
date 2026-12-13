package th.ac.mju.itsci.learnzy.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.ClassroomStudent;
import th.ac.mju.itsci.learnzy.entity.DailyQuotaUsage;
import th.ac.mju.itsci.learnzy.entity.ParentStudentLink;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.ClassroomStudentRepository;
import th.ac.mju.itsci.learnzy.repository.DailyQuotaUsageRepository;
import th.ac.mju.itsci.learnzy.repository.ParentStudentLinkRepository;
import th.ac.mju.itsci.learnzy.repository.UserAccountRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DailyQuotaService {

    public static final int STUDENT_DAILY_LIMIT = 30;
    public static final int CLASSROOM_DAILY_LIMIT = 400;
    public static final int RESERVE_LOCK_PERCENT = 85;
    public static final int WARNING_PERCENT = 80;
    public static final int PARENT_PREMIUM_DAILY_BONUS = 30;

    private final DailyQuotaUsageRepository quotaUsageRepository;
    private final ParentStudentLinkRepository parentStudentLinkRepository;
    private final ClassroomStudentRepository classroomStudentRepository;
    private final UserAccountRepository userAccountRepository;

    @Autowired
    public DailyQuotaService(DailyQuotaUsageRepository quotaUsageRepository,
                             ParentStudentLinkRepository parentStudentLinkRepository,
                             ClassroomStudentRepository classroomStudentRepository,
                             UserAccountRepository userAccountRepository) {
        this.quotaUsageRepository = quotaUsageRepository;
        this.parentStudentLinkRepository = parentStudentLinkRepository;
        this.classroomStudentRepository = classroomStudentRepository;
        this.userAccountRepository = userAccountRepository;
    }

    public DailyQuotaService(DailyQuotaUsageRepository quotaUsageRepository,
                             ParentStudentLinkRepository parentStudentLinkRepository) {
        this(quotaUsageRepository, parentStudentLinkRepository, null, null);
    }

    public QuotaStatusView getStudentQuotaStatus(Long classroomId, Long studentId, String studentName) {
        LocalDate today = LocalDate.now();
        DailyQuotaUsage usage = (classroomId != null && studentId != null)
                ? quotaUsageRepository.findFirstByUsageDateAndClassroomIdAndStudentId(today, classroomId, studentId).orElse(null)
                : null;
        List<DailyQuotaUsage> roomUsages = classroomId != null
                ? safeList(quotaUsageRepository.findByUsageDateAndClassroomId(today, classroomId))
                : List.of();
        int roomSum = roomUsages.stream()
                .mapToInt(u -> u.getCoreTurnsUsed() + u.getBonusTurnsUsed())
                .sum();
        int studentUsed = usage == null ? 0 : usage.getCoreTurnsUsed() + usage.getBonusTurnsUsed();
        int classroomUsed = Math.max(roomSum, studentUsed);
        int extraApproved = usage == null ? 0 : usage.getExtraReserveApproved();
        int parentPremiumQuota = resolveParentPremiumQuota(studentId);
        return buildStatusView(today, classroomId, studentUsed, extraApproved, parentPremiumQuota, classroomUsed);
    }

    public TeacherClassroomQuotaView getTeacherClassroomQuota(Long classroomId) {
        LocalDate today = LocalDate.now();
        List<DailyQuotaUsage> usages = safeList(quotaUsageRepository.findByUsageDateAndClassroomId(today, classroomId));
        Map<Long, DailyQuotaUsage> usageByStudent = new LinkedHashMap<>();
        int classroomUsed = 0;
        for (DailyQuotaUsage u : usages) {
            if (u.getStudentId() != null) {
                usageByStudent.put(u.getStudentId(), u);
            }
            classroomUsed += u.getCoreTurnsUsed() + u.getBonusTurnsUsed();
        }

        Set<Long> allStudentIds = new LinkedHashSet<>(usageByStudent.keySet());
        if (classroomStudentRepository != null) {
            for (ClassroomStudent cs : safeList(classroomStudentRepository.findByClassroomIdOrderByEnrolledAtDesc(classroomId))) {
                if (cs.getStudentId() != null) {
                    allStudentIds.add(cs.getStudentId());
                }
            }
        }

        Map<Long, String> displayNames = new HashMap<>();
        if (userAccountRepository != null && !allStudentIds.isEmpty()) {
            for (UserAccount ua : userAccountRepository.findAllById(allStudentIds)) {
                if (ua.getId() != null && ua.getDisplayName() != null && !ua.getDisplayName().isBlank()) {
                    displayNames.put(ua.getId(), ua.getDisplayName().trim());
                }
            }
        }

        int classroomPercent = Math.min(100, (int) Math.round((classroomUsed * 100.0) / Math.max(1, CLASSROOM_DAILY_LIMIT)));
        boolean classroomWarning = classroomPercent >= WARNING_PERCENT;
        boolean classroomReserveLock = classroomPercent >= RESERVE_LOCK_PERCENT;
        boolean classroomReviewMode = classroomUsed >= CLASSROOM_DAILY_LIMIT;
        String roomNotice = classroomReviewMode
                ? "โควตา AI ประจำวันของห้องเรียนครบ 100% แล้ว — นักเรียนเข้าสู่โหมดทบทวน"
                : classroomReserveLock
                        ? "โควตาห้องเรียนถึงระดับ 85% — สงวนโควตา 15% สุดท้ายสำหรับงานหลัก"
                        : classroomWarning
                                ? "ห้องเรียนใช้โควตา AI ไปแล้ว " + classroomPercent + "% ของโควตาประจำวัน"
                                : "";
        QuotaStatusView classroomStatus = new QuotaStatusView(
                today.toString(),
                classroomId,
                0,
                STUDENT_DAILY_LIMIT,
                0,
                0,
                0,
                classroomUsed,
                CLASSROOM_DAILY_LIMIT,
                classroomPercent,
                classroomWarning,
                classroomReserveLock,
                classroomReviewMode,
                false,
                roomNotice
        );

        List<StudentQuotaRow> rows = new ArrayList<>();
        for (Long sid : allStudentIds) {
            DailyQuotaUsage u = usageByStudent.get(sid);
            String name = displayNames.getOrDefault(sid,
                    u != null && !u.getStudentName().isBlank() ? u.getStudentName() : "นักเรียน #" + sid);
            rows.add(toStudentRow(today, classroomId, sid, name, u, classroomUsed));
        }
        rows.sort(Comparator.comparingInt(StudentQuotaRow::totalUsed).reversed()
                .thenComparing(StudentQuotaRow::studentName));

        return new TeacherClassroomQuotaView(classroomStatus, rows);
    }

    @Transactional
    public StudentQuotaRow approveReserve(Long classroomId, Long studentId, int extraTurns) {
        if (classroomId == null || studentId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุห้องเรียนและนักเรียน");
        }
        if (extraTurns < 1 || extraTurns > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "จำนวนโควตาเสริมต้องอยู่ระหว่าง 1 ถึง 20 ครั้ง");
        }
        LocalDate today = LocalDate.now();
        DailyQuotaUsage usage = quotaUsageRepository
                .findFirstByUsageDateAndClassroomIdAndStudentId(today, classroomId, studentId)
                .orElseGet(() -> newUsage(today, classroomId, studentId, resolveStudentName(studentId)));
        usage.setExtraReserveApproved(usage.getExtraReserveApproved() + extraTurns);
        if (usage.getStudentName().isBlank()) {
            usage.setStudentName(resolveStudentName(studentId));
        }
        usage.setUpdatedAt(LocalDateTime.now());
        DailyQuotaUsage saved = quotaUsageRepository.save(usage);

        List<DailyQuotaUsage> roomUsages = safeList(quotaUsageRepository.findByUsageDateAndClassroomId(today, classroomId));
        int roomSum = roomUsages.stream().mapToInt(u -> u.getCoreTurnsUsed() + u.getBonusTurnsUsed()).sum();
        int studentUsed = saved.getCoreTurnsUsed() + saved.getBonusTurnsUsed();
        int classroomUsed = Math.max(roomSum, studentUsed);
        String name = saved.getStudentName().isBlank() ? resolveStudentName(studentId) : saved.getStudentName();
        return toStudentRow(today, classroomId, studentId, name, saved, classroomUsed);
    }

    @Transactional
    public QuotaStatusView recordUsage(Long classroomId, Long studentId, String studentName, boolean isBonusMode) {
        if (classroomId == null || studentId == null) {
            return null;
        }
        LocalDate today = LocalDate.now();
        DailyQuotaUsage usage = quotaUsageRepository
                .findFirstByUsageDateAndClassroomIdAndStudentId(today, classroomId, studentId)
                .orElseGet(() -> newUsage(today, classroomId, studentId, studentName));
        if (studentName != null && !studentName.isBlank()) {
            String clean = studentName.trim();
            usage.setStudentName(clean.length() > 120 ? clean.substring(0, 120) : clean);
        }
        int premiumQuota = resolveParentPremiumQuota(studentId);
        usage.setParentPremiumBonus(premiumQuota);
        if (isBonusMode) {
            usage.setBonusTurnsUsed(usage.getBonusTurnsUsed() + 1);
        } else {
            usage.setCoreTurnsUsed(usage.getCoreTurnsUsed() + 1);
        }
        usage.setUpdatedAt(LocalDateTime.now());
        DailyQuotaUsage saved = quotaUsageRepository.save(usage);

        List<DailyQuotaUsage> roomUsages = safeList(quotaUsageRepository.findByUsageDateAndClassroomId(today, classroomId));
        int roomSum = roomUsages.stream().mapToInt(u -> u.getCoreTurnsUsed() + u.getBonusTurnsUsed()).sum();
        int studentUsed = saved.getCoreTurnsUsed() + saved.getBonusTurnsUsed();
        int classroomUsed = Math.max(roomSum, studentUsed);
        return buildStatusView(today, classroomId, studentUsed, saved.getExtraReserveApproved(), premiumQuota, classroomUsed);
    }

    private StudentQuotaRow toStudentRow(LocalDate today, Long classroomId, Long studentId,
                                         String studentName, DailyQuotaUsage usage, int classroomUsed) {
        int core = usage == null ? 0 : usage.getCoreTurnsUsed();
        int bonus = usage == null ? 0 : usage.getBonusTurnsUsed();
        int extra = usage == null ? 0 : usage.getExtraReserveApproved();
        int premium = resolveParentPremiumQuota(studentId);
        QuotaStatusView view = buildStatusView(today, classroomId, core + bonus, extra, premium, classroomUsed);
        return new StudentQuotaRow(
                studentId,
                studentName == null ? "" : studentName,
                core,
                bonus,
                core + bonus,
                view.studentLimit(),
                extra,
                premium,
                view.studentPercent(),
                view.warning80(),
                view.bonusLockedByReserve(),
                view.reviewModeOnly(),
                view.hasParentPremium()
        );
    }

    private QuotaStatusView buildStatusView(LocalDate today, Long classroomId, int studentUsed,
                                            int extraApproved, int parentPremiumQuota, int classroomUsed) {
        boolean hasParentPremium = parentPremiumQuota > 0;
        int studentLimit = STUDENT_DAILY_LIMIT + Math.max(0, extraApproved) + Math.max(0, parentPremiumQuota);
        int studentPercent = Math.min(100, (int) Math.round((studentUsed * 100.0) / Math.max(1, studentLimit)));
        int classroomLimit = CLASSROOM_DAILY_LIMIT;
        int classroomPercent = Math.min(100, (int) Math.round((classroomUsed * 100.0) / Math.max(1, classroomLimit)));

        boolean bypassClassroomLimit = hasParentPremium && studentUsed < studentLimit;
        boolean reviewModeOnly = !bypassClassroomLimit && (studentUsed >= studentLimit || classroomUsed >= classroomLimit);
        boolean bonusLockedByReserve = reviewModeOnly || (hasParentPremium
                ? studentPercent >= RESERVE_LOCK_PERCENT
                : (studentPercent >= RESERVE_LOCK_PERCENT
                        || (classroomPercent >= RESERVE_LOCK_PERCENT && extraApproved <= 0)));
        boolean warning80 = reviewModeOnly || bonusLockedByReserve
                || studentPercent >= WARNING_PERCENT
                || (!hasParentPremium && classroomPercent >= WARNING_PERCENT);

        String notice = "";
        if (reviewModeOnly) {
            notice = "โควตา AI ประจำวันครบ 100% แล้ว — เข้าสู่โหมดทบทวน (Review Mode): ดูหัวข้อจากสไลด์ครูและส่งงานที่ได้รับมอบหมายได้ตามปกติ";
        } else if (bonusLockedByReserve) {
            notice = "โควตาถึงระดับ 85% แล้ว — สงวนโควตา 15% สุดท้ายสำหรับงานหลักก่อนโจทย์ Bonus";
        } else if (warning80) {
            int maxPct = hasParentPremium ? studentPercent : Math.max(studentPercent, classroomPercent);
            notice = "ใช้โควตา AI ประจำวันไปแล้ว " + maxPct + "% (ใกล้ถึงขีดจำกัดรายวัน)";
        } else if (hasParentPremium) {
            notice = "เปิดใช้งานโควตาเสริมส่วนตัว Parent Premium (+" + parentPremiumQuota + " ครั้ง/วัน)";
        }

        return new QuotaStatusView(
                today.toString(),
                classroomId,
                studentUsed,
                studentLimit,
                extraApproved,
                parentPremiumQuota,
                studentPercent,
                classroomUsed,
                classroomLimit,
                classroomPercent,
                warning80,
                bonusLockedByReserve,
                reviewModeOnly,
                hasParentPremium,
                notice
        );
    }

    private int resolveParentPremiumQuota(Long studentId) {
        if (studentId == null || parentStudentLinkRepository == null) {
            return 0;
        }
        List<ParentStudentLink> links = safeList(parentStudentLinkRepository.findByStudentIdOrderByCreatedAtDesc(studentId));
        int best = 0;
        for (ParentStudentLink link : links) {
            if (link.getParentUserId() != null && link.isPdpaConsentAccepted() && link.isParentPremiumActive()) {
                int quota = link.getPremiumDailyQuota() > 0 ? link.getPremiumDailyQuota() : PARENT_PREMIUM_DAILY_BONUS;
                best = Math.max(best, quota);
            }
        }
        return best;
    }

    private DailyQuotaUsage newUsage(LocalDate today, Long classroomId, Long studentId, String studentName) {
        DailyQuotaUsage usage = new DailyQuotaUsage();
        usage.setUsageDate(today);
        usage.setClassroomId(classroomId);
        usage.setStudentId(studentId);
        String cleanName = studentName == null ? "" : studentName.trim();
        usage.setStudentName(cleanName.length() > 120 ? cleanName.substring(0, 120) : cleanName);
        usage.setUpdatedAt(LocalDateTime.now());
        return usage;
    }

    private String resolveStudentName(Long studentId) {
        if (userAccountRepository == null || studentId == null) return "";
        return userAccountRepository.findById(studentId)
                .map(UserAccount::getDisplayName)
                .filter(n -> n != null && !n.isBlank())
                .map(String::trim)
                .orElse("");
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    public record QuotaStatusView(
            String usageDate,
            Long classroomId,
            int studentUsed,
            int studentLimit,
            int studentExtraApproved,
            int parentPremiumQuota,
            int studentPercent,
            int classroomUsed,
            int classroomLimit,
            int classroomPercent,
            boolean warning80,
            boolean bonusLockedByReserve,
            boolean reviewModeOnly,
            boolean hasParentPremium,
            String notice) {}

    public record StudentQuotaRow(
            Long studentId,
            String studentName,
            int coreTurnsUsed,
            int bonusTurnsUsed,
            int totalUsed,
            int studentLimit,
            int extraReserveApproved,
            int parentPremiumQuota,
            int percent,
            boolean warning80,
            boolean bonusLockedByReserve,
            boolean reviewModeOnly,
            boolean hasParentPremium) {}

    public record TeacherClassroomQuotaView(
            QuotaStatusView classroomStatus,
            List<StudentQuotaRow> students) {}
}
