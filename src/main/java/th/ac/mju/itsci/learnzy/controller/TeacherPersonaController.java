package th.ac.mju.itsci.learnzy.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.entity.AiPersona;
import th.ac.mju.itsci.learnzy.entity.Classroom;
import th.ac.mju.itsci.learnzy.entity.UserAccount;
import th.ac.mju.itsci.learnzy.repository.AiPersonaRepository;
import th.ac.mju.itsci.learnzy.repository.ClassroomRepository;
import th.ac.mju.itsci.learnzy.repository.FaqCacheEntryRepository;
import th.ac.mju.itsci.learnzy.service.AuthService;

import java.util.List;

@RestController
@RequestMapping("/api/teacher/personas")
public class TeacherPersonaController {

    private static final List<PersonaPreset> PRESETS = List.of(
            new PersonaPreset("calm", "ครูใจเย็น", "พูดใจเย็น ให้กำลังใจ อธิบายสั้น ๆ ทีละแนวคิด ถามให้นักเรียนลองคิดก่อนให้คำใบ้"),
            new PersonaPreset("gamer", "โค้ชเกมเมอร์", "ใช้ภาษาสนุกเหมือนโค้ชเกม ชวนทำภารกิจทีละด่าน ชมความพยายาม ไม่เฉลยแทนนักเรียน"),
            new PersonaPreset("explorer", "นักสำรวจ", "ชวนตั้งข้อสังเกตและค้นหารูปแบบ ใช้คำถามปลายเปิด เชื่อมกับการสำรวจสิ่งรอบตัว"),
            new PersonaPreset("mentor", "พี่เลี้ยงแสนเป็นกันเอง", "คุยเป็นมิตร ไม่ตัดสินเมื่อตอบผิด แบ่งคำถามให้เล็กลงและค่อย ๆ เพิ่มความช่วยเหลือ"),
            new PersonaPreset("storyteller", "นักเล่าเรื่อง", "อธิบายแนวคิดด้วยเรื่องสั้นหรือสถานการณ์ใกล้ตัว เมื่อเกี่ยวข้อง แล้วถามให้นักเรียนสรุปด้วยคำของตัวเอง"),
            new PersonaPreset("experimenter", "ครูนักทดลอง", "ชวนคาดเดา ทดลองแทนค่า และสังเกตผลก่อนสรุป หลีกเลี่ยงการบอกข้อสรุปล่วงหน้า"),
            new PersonaPreset("logic", "โค้ชตรรกะ", "ชวนเรียงเหตุผลเป็นลำดับ ถามทีละข้อและให้นักเรียนอธิบายว่าทำไมจึงเลือกแนวทางนั้น"),
            new PersonaPreset("positive", "ครูพลังบวก", "ใช้คำชมอย่างจริงใจ เน้นความก้าวหน้าและความพยายาม ช่วยหาขั้นเล็ก ๆ ถัดไปเมื่อนักเรียนติดขัด")
    );

    private final AiPersonaRepository personaRepository;
    private final ClassroomRepository classroomRepository;
    private final FaqCacheEntryRepository faqCacheRepository;
    private final AuthService authService;

    public TeacherPersonaController(
            AiPersonaRepository personaRepository,
            ClassroomRepository classroomRepository,
            FaqCacheEntryRepository faqCacheRepository,
            AuthService authService) {
        this.personaRepository = personaRepository;
        this.classroomRepository = classroomRepository;
        this.faqCacheRepository = faqCacheRepository;
        this.authService = authService;
    }

    @GetMapping
    @Transactional
    public PersonaListResponse getPersonas(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = resolveScopedClassroom(caller, classroomId);
        if (classroom != null) {
            authService.verifyClassroomAccess(caller, classroom);
            seedPresets(classroom);
        }
        List<AiPersona> personas = classroom == null
                ? new java.util.ArrayList<>(personaRepository.findByClassroomIsNullOrderByIdAsc())
                : new java.util.ArrayList<>(personaRepository.findByClassroomIdOrderByIdAsc(classroom.getId()));
        AiPersona activeForClassroom = classroom == null ? null : personaRepository
                .findFirstByClassroomIdAndActiveTrueOrderByIdAsc(classroom.getId()).orElse(null);
        List<PersonaView> views = personas.stream()
                .map(persona -> {
                    boolean active = activeForClassroom == null ? persona.isActive()
                            : activeForClassroom.getId().equals(persona.getId());
                    return new PersonaView(persona.getId(), persona.getPresetKey(), persona.getName(), persona.getInstructions(),
                            persona.getAvatarData(), active);
                })
                .toList();
        return new PersonaListResponse(views, classroom == null ? "คณิตศาสตร์" : classroom.getSubjectName());
    }

    private void seedPresets(Classroom classroom) {
        List<AiPersona> existing = personaRepository.findByClassroomIdOrderByIdAsc(classroom.getId());
        java.util.Set<String> existingKeys = existing.stream().map(AiPersona::getPresetKey)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        for (PersonaPreset preset : PRESETS) {
            if (existingKeys.contains(preset.key())) continue;
            AiPersona persona = new AiPersona();
            persona.setPresetKey(preset.key());
            persona.setName(preset.name());
            persona.setInstructions(preset.instructions());
            persona.setAvatarData("/personas/" + preset.key() + ".svg");
            persona.setActive(false);
            persona.setClassroom(classroom);
            personaRepository.save(persona);
        }
        List<AiPersona> seeded = personaRepository.findByClassroomIdOrderByIdAsc(classroom.getId());
        boolean hasActive = seeded.stream().anyMatch(AiPersona::isActive);
        if (!hasActive && !seeded.isEmpty()) {
            // Only update this classroom's rows; never mutate shared classroom_id IS NULL rows.
            seeded.forEach(persona -> persona.setActive("calm".equals(persona.getPresetKey())));
            personaRepository.flush();
        }
    }

    @PostMapping
    @Transactional
    public PersonaListResponse createPersona(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(name = "classroomId", required = false) Long classroomId,
            @RequestBody(required = false) PersonaRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || request.name() == null || request.name().isBlank()
                || request.instructions() == null || request.instructions().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกชื่อสไตล์และแนวทางการสอน");
        }
        String name = request.name().trim();
        String instructions = request.instructions().trim();
        if (name.length() > 80 || instructions.length() > 1_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อไม่เกิน 80 ตัวอักษร และแนวทางไม่เกิน 1,000 ตัวอักษร");
        }
        Classroom classroom = resolveScopedClassroom(caller, classroomId);
        if (classroom == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "สร้างห้องเรียนก่อนเพิ่มสไตล์การสอน");
        authService.verifyClassroomAccess(caller, classroom);
        personaRepository.findByClassroomIdOrderByIdAsc(classroom.getId()).forEach(persona -> persona.setActive(false));
        personaRepository.flush();

        AiPersona persona = new AiPersona();
        persona.setName(name);
        persona.setInstructions(instructions);
        String rawAvatar = request.avatarData() == null ? "" : request.avatarData().trim();
        String validatedAvatar = (rawAvatar.startsWith("/personas/") && rawAvatar.endsWith(".svg") && !rawAvatar.contains(".."))
                ? rawAvatar
                : authService.validateAvatarData(rawAvatar);
        persona.setAvatarData(validatedAvatar.isEmpty() ? null : validatedAvatar);
        persona.setActive(true);
        persona.setClassroom(classroom);
        personaRepository.save(persona);
        faqCacheRepository.deleteByClassroomId(classroom.getId());
        return getPersonas(authHeader, classroom.getId());
    }

    @PutMapping("/{personaId}")
    @Transactional
    public PersonaListResponse updatePersona(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("personaId") Long personaId,
            @RequestParam(name = "classroomId", required = false) Long classroomId,
            @RequestBody(required = false) PersonaRequest request) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        if (request == null || request.name() == null || request.name().isBlank()
                || request.instructions() == null || request.instructions().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณากรอกชื่อสไตล์และแนวทางการสอน");
        }
        if (request.name().trim().length() > 80 || request.instructions().trim().length() > 1_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อไม่เกิน 80 ตัวอักษร และแนวทางไม่เกิน 1,000 ตัวอักษร");
        }
        Classroom classroom = resolveScopedClassroom(caller, classroomId);
        if (classroom == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน");
        authService.verifyClassroomAccess(caller, classroom);
        AiPersona persona = personaRepository.findById(personaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบสไตล์การสอน"));
        if (persona.getClassroom() == null || !classroom.getId().equals(persona.getClassroom().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบสไตล์การสอนในห้องเรียนนี้");
        }
        persona.setName(request.name().trim());
        persona.setInstructions(request.instructions().trim());
        String rawAvatar = request.avatarData() == null ? "" : request.avatarData().trim();
        String validatedAvatar = (rawAvatar.startsWith("/personas/") && rawAvatar.endsWith(".svg") && !rawAvatar.contains(".."))
                ? rawAvatar
                : authService.validateAvatarData(rawAvatar);
        persona.setAvatarData(validatedAvatar.isEmpty() ? null : validatedAvatar);
        personaRepository.save(persona);
        faqCacheRepository.deleteByClassroomId(classroom.getId());
        return getPersonas(authHeader, classroom.getId());
    }

    @PutMapping("/{personaId}/activate")
    @Transactional
    public PersonaListResponse activatePersona(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @PathVariable("personaId") Long personaId,
            @RequestParam(name = "classroomId", required = false) Long classroomId) {
        UserAccount caller = authService.requireUser(authHeader, "TEACHER", "ADMIN");
        Classroom classroom = resolveScopedClassroom(caller, classroomId);
        if (classroom == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "ยังไม่มีห้องเรียน");
        authService.verifyClassroomAccess(caller, classroom);
        List<AiPersona> roomPersonas = personaRepository.findByClassroomIdOrderByIdAsc(classroom.getId());
        if (roomPersonas.stream().noneMatch(persona -> personaId.equals(persona.getId()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบสไตล์การสอนที่เลือกในห้องเรียนนี้");
        }
        roomPersonas.forEach(persona -> persona.setActive(personaId.equals(persona.getId())));
        faqCacheRepository.deleteByClassroomId(classroom.getId());
        return getPersonas(authHeader, classroom.getId());
    }

    private Classroom resolveScopedClassroom(UserAccount caller, Long classroomId) {
        if (classroomId != null) {
            return classroomRepository.findById(classroomId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบห้องเรียน"));
        }
        if ("TEACHER".equalsIgnoreCase(caller.getRole())) {
            return classroomRepository.findByOwnerTeacherIdOrderByIdAsc(caller.getId()).stream().findFirst().orElse(null);
        }
        return classroomRepository.findFirstByOrderByIdAsc().orElse(null);
    }

    public record PersonaRequest(String name, String instructions, String avatarData) {}
    public record PersonaView(Long id, String presetKey, String name, String instructions, String avatarData, boolean active) {}
    public record PersonaListResponse(List<PersonaView> personas, String subjectName) {}
    private record PersonaPreset(String key, String name, String instructions) {}
}
