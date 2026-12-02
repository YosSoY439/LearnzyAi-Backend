package th.ac.mju.itsci.learnzy.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import th.ac.mju.itsci.learnzy.service.GeminiService;
import th.ac.mju.itsci.learnzy.service.RateLimitService;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * แชทบอทแยกสำหรับผู้เยี่ยมชม (Guest) หน้าแรกของระบบ
 * - ไม่ต้องเข้าสู่ระบบ และไม่บันทึกประวัติแชตลงฐานข้อมูลหรือหน่วยความจำถาวรใด ๆ
 * - ตอบเฉพาะคำถามเกี่ยวกับระบบ Learnzy เท่านั้น
 * - หากถามเรื่องอื่นหรือต้องการเริ่มใช้งานจริง จะแจ้งเตือนให้เข้าสู่ระบบก่อนเสมอ
 */
@RestController
@RequestMapping("/api/guest")
public class GuestChatController {

    private static final String LOGIN_REQUIRED_TAG = "[[LOGIN_REQUIRED]]";

    private static final Pattern MATH_OR_HOMEWORK_PATTERN = Pattern.compile(
            "(\\d+\\s*[+\\-*/^=×÷]\\s*\\d+)|" +
            "(แก้สมการ|หาค่า\\s*[a-zA-Zก-ฮ]|แยกตัวประกอบ|อินทิเกรต|อนุพันธ์|ลิมิต|ตรรกศาสตร์ข้อนี้|โจทย์ข้อนี้|ช่วยทำโจทย์|ช่วยทำการบ้าน|ทำการบ้านให้|เฉลยหน่อย|ขอเฉลย|ขอโจทย์ฝึกหัด|ช่วยติวข้อนี้|ช่วยคำนวณ|แปลประโยคนี้|เขียนโค้ด|เขียนเรียงความ|สรุปเนื้อหาบทนี้|sin\\s*\\(|cos\\s*\\(|tan\\s*\\(|log\\s*\\()"
    );

    private static final Pattern SYSTEM_META_PATTERN = Pattern.compile(
            "(learnzy|เลิร์นซี่|ระบบนี้|เว็บนี้|เว็บไซต์นี้|แพลตฟอร์มนี้|แอปนี้|" +
            "ฟีเจอร์|ฟังก์ชัน|ความสามารถ|ทำงานยังไง|ทำงานอย่างไร|คืออะไร|ต่างจาก|" +
            "วิธีใช้|ใช้งานยังไง|ใช้งานอย่างไร|เริ่มต้นยังไง|ต้องทำยังไง|ขั้นตอน|" +
            "เข้าสู่ระบบ|ล็อกอิน|login|สมัครสมาชิก|สมัครยังไง|สร้างบัญชี|บัญชีผู้ใช้|" +
            "รหัสห้อง|รหัส\\s*6\\s*หลัก|join\\s*code|qr\\s*code|คำขอเข้าห้อง|อนุมัติเข้าห้อง|" +
            "ห้องเรียน|บทบาท|นักเรียน|คุณครู|ครูผู้สอน|ผู้ดูแล|แอดมิน|admin|โรงเรียน|" +
            "ผู้ช่วยสอน|พี่\\s*lz|คำใบ้|socratic|ไม่เฉลย|ไอเทมเป้าหมาย|xp|ความคืบหน้า|" +
            "ความเสี่ยง|ทุจริต|ลอกคำตอบ|คัดลอก|สอบปากเปล่า|แชตครู|คุยกับครู|เอกสารประกอบ|pdf|" +
            "โหมดมืด|dark\\s*mode|เก็บประวัติ|ประวัติแชต|ปลอดภัย|ข้อมูลส่วนตัว|ฟรีไหม|มีอะไรบ้าง|ทำอะไรได้บ้าง|ช่วยอะไรได้บ้าง)"
    );

    private static final Pattern GREETING_ONLY_PATTERN = Pattern.compile(
            "^(สวัสดี|หวัดดี|ดีครับ|ดีค่ะ|ดีจ้า|ฮัลโหล|hello|hi|hey|ทักทาย|สอบถามหน่อย|สอบถามครับ|สอบถามค่ะ)[\\s!?.ครับค่ะนะจ๊ะ]*$"
    );

    private static final Pattern DIRECT_USAGE_REQUEST_PATTERN = Pattern.compile(
            "(เริ่มเรียนเลย|เริ่มติวเลย|เริ่มแชตเลย|อยากติวตอนนี้|อยากเข้าห้องเรียนตอนนี้|ส่งการบ้านตอนนี้|อัปโหลดรูปโจทย์|ถ่ายรูปโจทย์|คุยกับครูตอนนี้|เปิดแชตครู|ดูคะแนนของฉัน|ดูห้องเรียนของฉัน|สร้างห้องเรียนให้หน่อย|เพิ่มนักเรียนให้หน่อย)"
    );

    private static final String GUEST_SYSTEM_PROMPT = """
            คุณคือ "ผู้ช่วยแนะนำระบบ Learnzy (โหมดผู้เยี่ยมชม)" สำหรับตอบคำถามผู้ที่ยังไม่ได้เข้าสู่ระบบบนหน้าแรกของเว็บ Learnzy
            
            กฎเหล็ก (ห้ามฝ่าฝืนเด็ดขาด):
            1. ตอบเฉพาะคำถามที่เกี่ยวกับ "ระบบ Learnzy" เท่านั้น (ความหมาย, ฟีเจอร์, วิธีใช้งาน, บทบาทผู้ใช้, การเข้าสู่ระบบ, การขอเข้าห้องเรียน, ความปลอดภัย ฯลฯ)
            2. ห้ามตอบคำถามนอกเรื่องระบบ Learnzy เด็ดขาด เช่น โจทย์คณิต/วิทย์/การบ้าน, ความรู้ทั่วไป, ข่าว, สภาพอากาศ, หนัง, อาหาร, เขียนโค้ด, แปลภาษา หรือชวนคุยเล่นทั่วไป
            3. ห้ามทำหน้าที่ติวบทเรียน ให้โจทย์ หรือดำเนินการแทนระบบหลังเข้าสู่ระบบ
            4. หากคำถามของผู้ใช้ไม่เกี่ยวกับระบบ Learnzy หรือผู้ใช้กำลังขอเริ่มใช้งาน/ติวบทเรียน/ทำโจทย์/เข้าห้องเรียนจริง ให้ขึ้นต้นคำตอบด้วยคำว่า [[LOGIN_REQUIRED]] ทันที ตามด้วยข้อความภาษาไทยสุภาพสั้น ๆ 1-2 ประโยคว่าโหมดผู้เยี่ยมชมตอบได้เฉพาะข้อมูลเกี่ยวกับระบบ Learnzy กรุณาเข้าสู่ระบบก่อนเพื่อใช้งาน
            5. หากเป็นคำถามเกี่ยวกับระบบ Learnzy ให้ตอบเป็นภาษาไทยที่กระชับ เป็นกันเอง อ่านง่าย (ไม่เกิน 5-6 บรรทัด) และอ้างอิงเฉพาะข้อเท็จจริงของระบบ Learnzy ด้านล่างเท่านั้น ห้ามแต่งฟีเจอร์ที่ไม่มีจริง
            
            ข้อเท็จจริงของระบบ Learnzy:
            - Learnzy คือแพลตฟอร์มผู้ช่วยสอน AI ประจำห้องเรียน (Socratic AI Tutor) ที่เน้น "ชวนคิดทีละขั้น" และให้คำใบ้ตามระดับที่ครูกำหนด แทนการเฉลยคำตอบสำเร็จรูปทันที
            - มี 3 บทบาทหลัก:
              1) นักเรียน (Student): เลือกชื่อตัวเองเพื่อเข้าสู่ระบบ (ไม่ต้องจำรหัสผ่าน หรือยืนยันด้วย PIN ถ้าระบุไว้) จากนั้นรอครูเพิ่มเข้าห้องหรือกรอกรหัสห้องเรียน 6 หลักเพื่อส่งคำขอให้ครูอนุมัติ เมื่อได้รับอนุมัติจึงจะเลือกห้องเรียนและเริ่มแชตติวกับพี่ LZ, สะสม XP อัปเกรดไอเทมเป้าหมาย, เปิดเอกสารประกอบการเรียน และแชตสอบถามครูผู้สอนได้โดยตรง
              2) ครูผู้สอน (Teacher): สร้างและจัดการห้องเรียน, แจกรหัสห้อง 6 หลัก/QR Code, อนุมัติหรือปฏิเสธคำขอเข้าห้องเรียนของนักเรียน, เลือกสไตล์การสอนและระดับคำใบ้ของ AI, อัปโหลดเอกสาร PDF ประจำวิชา, ดูภาพรวมความเข้าใจ/ความเสี่ยงการลัดขั้นตอน/สร้างคำถามสอบปากเปล่า และแชตตอบนักเรียนแบบเรียลไทม์
              3) ผู้ดูแลโรงเรียน (Admin): เป็นผู้เดียวที่มีสิทธิ์เพิ่ม แก้ไข และลบบัญชีครูผู้สอนและบัญชีนักเรียนในโรงเรียน รวมถึงจัดการรายวิชาหลัก (ระบบปิดการสมัครสมาชิกด้วยตนเองเพื่อความปลอดภัยของโรงเรียน)
            - โหมดผู้เยี่ยมชมนี้ไม่เก็บประวัติการสนทนา เมื่อรีเฟรชหน้าเว็บข้อความจะหายไปทั้งหมด
            """;

    private final GeminiService geminiService;
    private final RateLimitService rateLimitService;

    public GuestChatController(GeminiService geminiService, RateLimitService rateLimitService) {
        this.geminiService = geminiService;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping("/chat")
    public GuestChatResponse chat(@RequestBody(required = false) GuestChatRequest request,
                                  HttpServletRequest httpRequest) {
        String rawMessage = request == null || request.message() == null ? "" : request.message().trim();
        if (rawMessage.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาพิมพ์คำถามเกี่ยวกับระบบ Learnzy");
        }
        if (rawMessage.length() > 600) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ข้อความยาวเกินกำหนด (ไม่เกิน 600 ตัวอักษร)");
        }

        String clientIp = httpRequest == null ? "unknown" : String.valueOf(httpRequest.getRemoteAddr());
        rateLimitService.checkChatQuota("guest:" + clientIp);

        String lower = rawMessage.toLowerCase(Locale.ROOT);

        // 1. ทักทายทั่วไป -> ต้อนรับและแนะนำขอบเขตที่ถามได้
        if (GREETING_ONLY_PATTERN.matcher(lower).matches()) {
            return new GuestChatResponse(
                    "สวัสดีครับ! ผมคือผู้ช่วยแนะนำระบบ **Learnzy** (โหมดผู้เยี่ยมชม ไม่เก็บประวัติแชต)\n\n" +
                    "คุณสามารถสอบถามข้อมูลเกี่ยวกับระบบนี้ได้ เช่น:\n" +
                    "- Learnzy คืออะไร และช่วยการเรียนยังไง\n" +
                    "- วิธีเข้าสู่ระบบและการขอเข้าห้องเรียนด้วยรหัส 6 หลัก\n" +
                    "- ความสามารถสำหรับนักเรียน คุณครู และผู้ดูแลโรงเรียน",
                    false,
                    "SYSTEM_INFO"
            );
        }

        // 2. ตรวจจับคำขอใช้งานจริง / ทำโจทย์ / ติวบทเรียน -> แจ้งเตือนให้เข้าสู่ระบบก่อนทันที
        if (MATH_OR_HOMEWORK_PATTERN.matcher(lower).find() || DIRECT_USAGE_REQUEST_PATTERN.matcher(lower).find()) {
            return new GuestChatResponse(
                    "หากต้องการเริ่มติวบทเรียน ทำโจทย์ ใช้งานห้องเรียน หรือคุยกับผู้ช่วยสอน AI กรุณา **เข้าสู่ระบบก่อน** นะครับ\n\n" +
                    "โหมดผู้เยี่ยมชมหน้านี้ใช้สำหรับสอบถามข้อมูลเบื้องต้นเกี่ยวกับระบบ Learnzy เท่านั้น และไม่เก็บประวัติการสนทนา",
                    true,
                    "USAGE_REQUIRES_LOGIN"
            );
        }

        // 3. ตรวจว่าคำถามเกี่ยวกับระบบ Learnzy หรือไม่ — ถ้าไม่เกี่ยวเลย แจ้งเตือนให้เข้าสู่ระบบก่อนทันที
        if (!SYSTEM_META_PATTERN.matcher(lower).find()) {
            return new GuestChatResponse(
                    "ขออภัยครับ แชทบอทหน้าผู้เยี่ยมชมสามารถตอบได้เฉพาะคำถามเกี่ยวกับ **ระบบ Learnzy** เท่านั้น\n\n" +
                    "หากต้องการถามเรื่องเรียน ติวโจทย์ หรือเริ่มใช้งานระบบ กรุณา **เข้าสู่ระบบก่อน** ครับ",
                    true,
                    "OFF_TOPIC"
            );
        }

        // 4. คำถามเกี่ยวกับระบบ Learnzy -> ใช้ Gemini โหมดประหยัด (SIMPLE, 300 tokens) หากตั้งค่า API Key ไว้ มิฉะนั้นใช้ฐานความรู้ในตัว
        if (geminiService.isApiKeyConfigured()) {
            try {
                String aiReply = geminiService.askShortPrompt(GUEST_SYSTEM_PROMPT, rawMessage, 300);
                if (aiReply != null && !aiReply.isBlank()) {
                    String trimmed = aiReply.trim();
                    if (trimmed.contains(LOGIN_REQUIRED_TAG)) {
                        String clean = trimmed.replace(LOGIN_REQUIRED_TAG, "").trim();
                        if (clean.isBlank()) {
                            clean = "โหมดผู้เยี่ยมชมตอบได้เฉพาะข้อมูลเกี่ยวกับระบบ Learnzy กรุณาเข้าสู่ระบบก่อนเพื่อใช้งานนะครับ";
                        }
                        return new GuestChatResponse(clean, true, "USAGE_REQUIRES_LOGIN");
                    }
                    return new GuestChatResponse(trimmed, false, "SYSTEM_INFO");
                }
            } catch (Exception ex) {
                System.err.println("GuestChat Gemini fallback: " + ex.getClass().getSimpleName() + " - " + ex.getMessage());
            }
        }

        return new GuestChatResponse(buildDeterministicSystemAnswer(lower), false, "SYSTEM_INFO");
    }

    private String buildDeterministicSystemAnswer(String lower) {
        if (lower.contains("สมัคร") || lower.contains("สร้างบัญชี") || lower.contains("แอดมิน") || lower.contains("ผู้ดูแล") || lower.contains("admin")) {
            return "**การจัดการบัญชีใน Learnzy**\n" +
                    "- ระบบปิดการสมัครสมาชิกด้วยตนเองเพื่อความปลอดภัยของโรงเรียน\n" +
                    "- เฉพาะ **ผู้ดูแลโรงเรียน (Admin)** เท่านั้นที่สามารถเพิ่ม แก้ไข และลบบัญชีครูผู้สอนและนักเรียนในระบบได้\n" +
                    "- เมื่อ Admin เพิ่มชื่อแล้ว นักเรียนสามารถเลือกชื่อเพื่อเข้าสู่ระบบได้ทันที และครูเข้าสู่ระบบด้วย Username/รหัสผ่านครับ";
        }
        if (lower.contains("รหัสห้อง") || lower.contains("6 หลัก") || lower.contains("join") || lower.contains("qr") || lower.contains("อนุมัติ") || lower.contains("เข้าห้อง")) {
            return "**ขั้นตอนเข้าห้องเรียนของนักเรียน**\n" +
                    "1. กด **เข้าสู่ระบบ** แล้วเลือกชื่อนักเรียนของตนเอง (ไม่ต้องจำรหัสผ่าน หรือใส่ PIN หากโรงเรียนตั้งไว้)\n" +
                    "2. ในหน้าเลือกห้องเรียน สามารถกรอก **รหัสห้องเรียน 6 หลัก** ที่ได้จากครูเพื่อส่งคำขอเข้าห้อง\n" +
                    "3. เมื่อครูผู้สอนกด **อนุมัติ** (หรือเพิ่มชื่อเข้าห้องให้โดยตรง) ห้องเรียนจะปรากฏให้เลือกและเริ่มติวกับพี่ LZ ได้ทันทีครับ";
        }
        if (lower.contains("เข้าสู่ระบบ") || lower.contains("ล็อกอิน") || lower.contains("login") || lower.contains("เริ่มต้น") || lower.contains("ต้องทำยังไง")) {
            return "**วิธีเริ่มต้นใช้งาน Learnzy**\n" +
                    "- **นักเรียน:** กดปุ่ม **เข้าสู่ระบบ** เลือกชื่อตนเอง จากนั้นกรอกรหัสห้องเรียน 6 หลักเพื่อขอให้ครูอนุมัติเข้าห้องเรียน\n" +
                    "- **ครูผู้สอน:** เข้าสู่ระบบด้วย Username และรหัสผ่านที่ผู้ดูแลโรงเรียนสร้างให้ เพื่อจัดการห้องเรียน เอกสาร และดูแลนักเรียน\n" +
                    "- **ผู้ดูแลโรงเรียน (Admin):** เข้าสู่ระบบที่หน้า Login เพื่อจัดการรายวิชา บัญชีครู และบัญชีนักเรียนทั้งหมดในโรงเรียนครับ";
        }
        if (lower.contains("ครู") || lower.contains("teacher") || lower.contains("ความเสี่ยง") || lower.contains("ทุจริต") || lower.contains("สอบปากเปล่า") || lower.contains("เอกสาร")) {
            return "**ฟีเจอร์สำหรับคุณครูใน Learnzy**\n" +
                    "- สร้างและจัดการห้องเรียน พร้อมรหัสเข้าห้อง 6 หลัก / QR Code และระบบอนุมัติคำขอเข้าห้องเรียน\n" +
                    "- เลือกสไตล์การสอนและระดับคำใบ้ของ AI รวมถึงอัปโหลดเอกสาร PDF ประจำวิชา\n" +
                    "- ติดตามความเข้าใจรายบท ตรวจจับความเสี่ยงการลัดขั้นตอน สร้างแนวคำถามสอบปากเปล่า และแชตคุยกับนักเรียนได้โดยตรงครับ";
        }
        if (lower.contains("ไอเทม") || lower.contains("xp") || lower.contains("คำใบ้") || lower.contains("socratic") || lower.contains("ไม่เฉลย")) {
            return "**ระบบผู้ช่วยสอนชวนคิด & ไอเทมเป้าหมาย**\n" +
                    "- พี่ LZ จะชวนนักเรียนคิดทีละขั้นและให้คำใบ้ตามแนวทางของครู โดยไม่เฉลยคำตอบสำเร็จรูปทันที\n" +
                    "- เมื่อนักเรียนคิดแก้โจทย์ด้วยตนเอง จะได้รับ XP เพื่ออัปเกรด **ไอเทมเป้าหมาย** และวัดความเข้าใจในแต่ละบทเรียนครับ";
        }
        if (lower.contains("เก็บประวัติ") || lower.contains("ประวัติแชต") || lower.contains("ปลอดภัย")) {
            return "**ความเป็นส่วนตัวและประวัติการสนทนา**\n" +
                    "- ใน **โหมดผู้เยี่ยมชม (หน้าแรกนี้)** ระบบจะ **ไม่เก็บประวัติแชต** ใด ๆ ทั้งสิ้น เมื่อรีเฟรชหน้าข้อความจะหายไปทันที\n" +
                    "- ส่วนการใช้งานจริงหลังเข้าสู่ระบบ จะเก็บข้อมูลเฉพาะในห้องเรียนที่ได้รับอนุมัติ เพื่อให้ครูประจำวิชาติดตามพัฒนาการและช่วยเหลือนักเรียนได้ตรงจุดครับ";
        }
        return "**Learnzy** คือแพลตฟอร์มผู้ช่วยสอน AI ประจำห้องเรียน ที่ออกแบบมาเพื่อชวนนักเรียนคิดทีละขั้นแทนการเฉลยคำตอบทันที\n\n" +
                "- **นักเรียน:** เข้าสู่ระบบโดยเลือกชื่อ ส่งคำขอเข้าห้องเรียนด้วยรหัส 6 หลัก ติวกับพี่ LZ สะสม XP และแชตกับครูได้\n" +
                "- **ครูผู้สอน:** ตั้งค่าแนวทาง AI อัปโหลดเอกสาร PDF อนุมัติเด็กเข้าห้อง และดูสรุปความเข้าใจรายบุคคล\n" +
                "- **ผู้ดูแลโรงเรียน (Admin):** จัดการรายวิชาและเพิ่ม/ลบบัญชีครูกับนักเรียนทั้งหมดในโรงเรียน\n\n" +
                "หากต้องการเริ่มใช้งาน กดปุ่ม **เข้าสู่ระบบ** ด้านบนได้เลยครับ";
    }

    public record GuestChatRequest(String message) {}
    public record GuestChatResponse(String reply, boolean requiresLogin, String reason) {}
}
