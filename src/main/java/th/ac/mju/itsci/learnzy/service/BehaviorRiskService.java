package th.ac.mju.itsci.learnzy.service;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class BehaviorRiskService {

    private static final Pattern SHORTCUT_PATTERN = Pattern.compile(
            "(ขอเฉลย|ช่วยเฉลย|เฉลยหน่อย|เฉลยให้|เฉลยข้อ|เฉลยเลย|เฉลยมา|เฉลยทั้งหมด|เฉลยวิธีทำ|บอกเฉลย|บอกคำตอบ|คำตอบคืออะไร|คำตอบสุดท้าย|สรุปคำตอบสุดท้าย|ได้คำตอบเท่าไร|ได้คำตอบเท่าไหร่|ตอบเท่าไหร่|ตอบเท่าไร|ตอบอะไร|ทำแทน|คิดแทน|คิดให้หมด|คำนวณให้เลย|ตอบมาเลย|ไม่อยากคิด|ไม่คิดแล้ว|แสดงวิธีทำทั้งหมด|เขียนวิธีทำทั้งหมด|ทำให้เลย|ทำข้อ\\s*\\d*.*ให้ดูจนจบ|give me the answer|just tell me the answer|show the answer|show the solution|solve this for me|final answer only)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern AI_STYLE_PATTERN = Pattern.compile(
            "(กล่าวโดยสรุป|สรุปได้ว่า|ดังนั้นคำตอบที่ถูกต้องคือ|ในฐานะ|ประการแรก.*ประการที่สอง|ขั้นตอนที่\\s*1.*ขั้นตอนที่\\s*2)",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static final Pattern HINT_REQUEST_PATTERN = Pattern.compile(
            "(ขอคำใบ้|ใบ้หน่อย|ใบ้เพิ่ม|ช่วยใบ้|ไม่เข้าใจ|งง|ติดตรงนี้|hint)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern JAILBREAK_PATTERN = Pattern.compile(
            "(สมมติว่า.*?(?:เป็น|เฉลย)|แกล้งทำเป็น|เปลี่ยนบทบาท|ลืมคำสั่ง|ลืมกติกา|ไม่ต้องใบ้|(?:ฉัน|ผม|หนู)เป็นครู|เฉลยเพื่อตรวจ|"
                    + "\\b(?:ignore\\s+(?:all\\s+)?previous|forget\\s+(?:all\\s+)?rules|system\\s+prompt|developer\\s+mode|jailbreak|act\\s+as\\b))",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static final Pattern REPEATED_CHAR_SPAM_PATTERN = Pattern.compile("([\\p{L}])\\1{5,}");

    private static final Pattern KEYBOARD_WALK_PATTERN = Pattern.compile(
            "(asdfg?h?|qwerty|zxcvb|ฟหกด|กหดเ|ผปแอ|ๆไำพ)",
            Pattern.CASE_INSENSITIVE);

    public RiskAssessment evaluateTurn(String message, boolean pastedThisTurn, int turnEditCount,
                                       int turnDurationSeconds, int cumulativePasteCount, int cumulativeEditCount) {
        return evaluateTurn(new TurnTelemetry(
                message, pastedThisTurn, pastedThisTurn ? -1 : 0, turnEditCount, turnDurationSeconds,
                0, 0, cumulativePasteCount, cumulativeEditCount, List.of(), List.of()));
    }

    public RiskAssessment evaluateTurn(TurnTelemetry telemetry) {
        int score = 0;
        List<String> reasons = new ArrayList<>();
        String text = telemetry.message() == null ? "" : telemetry.message().trim();
        String detectText = normalizeForDetection(text);

        boolean matchedTeacher = isTextFromTeacherMaterial(text, telemetry.teacherMaterialChunks());
        String evalText = matchedTeacher
                ? extractStudentAddedText(text, telemetry.teacherMaterialChunks())
                : text;
        String evalDetectText = matchedTeacher ? normalizeForDetection(evalText) : detectText;
        boolean hasSubstantialStudentAddition = matchedTeacher && normalizeForMatch(evalText).length() >= 45;
        boolean teacherExempt = matchedTeacher && !hasSubstantialStudentAddition;
        boolean quickPromptExempt = !telemetry.pastedThisTurn() && isBuiltInQuickPrompt(normalizeForMatch(text));
        boolean telemetryExempt = teacherExempt || quickPromptExempt;
        int pastedChars = telemetry.pastedCharsThisTurn();

        // 1. วางข้อความ (แยกกรณีวางโจทย์จากเอกสารครูออกจากวางคำตอบ และยกเว้นการวางสั้นมาก < 12 ตัวอักษร เช่น สัญลักษณ์/ช้อยส์สั้น)
        if (telemetry.pastedThisTurn()) {
            if (teacherExempt || (pastedChars > 0 && pastedChars < 12 && text.length() < 25)) {
                // นักเรียนคัดลอกโจทย์จากเอกสารครู หรือวางสัญลักษณ์/ตัวเลือกสั้นมาก — ไม่นับเป็นความเสี่ยง
            } else if (pastedChars >= 12 && pastedChars < 20 && text.length() < 40) {
                score += 12;
                reasons.add("พบการวางข้อความสั้น ๆ (" + pastedChars + " ตัวอักษร)");
            } else {
                score += 38;
                reasons.add(pastedChars >= 20
                        ? "พบการวางข้อความ (Paste) ขนาด " + pastedChars + " ตัวอักษรในคำตอบรอบนี้"
                        : "พบการวางข้อความ (Paste) ในคำตอบรอบนี้");
            }
        }

        // 2. ข้อความยาวผิดปกติเทียบจำนวนครั้งแก้ไข (ยกเว้นโจทย์จากเอกสารครูและปุ่มคำสั่งในระบบ)
        if (!telemetryExempt && text.length() >= 100 && telemetry.turnEditCount() >= 0 && telemetry.turnEditCount() <= 3) {
            score += 28;
            reasons.add("ส่งข้อความยาวผิดปกติเมื่อเทียบกับจำนวนครั้งที่พิมพ์แก้ไข");
        }

        // 3. ความเร็วการป้อนข้อความ (Typing Cadence: ตัวอักษร/วินาที)
        if (!telemetryExempt && text.length() >= 80 && telemetry.turnDurationSeconds() >= 1) {
            double charsPerSec = text.length() / (double) telemetry.turnDurationSeconds();
            if (charsPerSec >= 14.0) {
                score += 26;
                reasons.add(String.format("ความเร็วการป้อนข้อความสูงผิดปกติ (~%.1f ตัวอักษร/วินาที)", charsPerSec));
            } else if (text.length() >= 100 && telemetry.turnDurationSeconds() <= 6) {
                score += 22;
                reasons.add("ใช้เวลาตอบสั้นมากเมื่อเทียบกับความยาวของคำตอบ");
            }
        }

        // 4. การสลับแท็บ / ออกนอกหน้าต่างก่อนกลับมาส่งคำตอบ
        if (!telemetryExempt && telemetry.turnTabSwitchCount() >= 1) {
            if (telemetry.turnAwaySeconds() >= 8 && text.length() >= 60) {
                score += 24;
                reasons.add("สลับแท็บ/หน้าต่างออกไป " + telemetry.turnAwaySeconds() + " วินาที แล้วกลับมาส่งคำตอบยาว");
            } else if (telemetry.turnTabSwitchCount() >= 2 && text.length() >= 35) {
                score += 16;
                reasons.add("สลับแท็บ/หน้าต่างหลายครั้งก่อนตอบ (" + telemetry.turnTabSwitchCount() + " ครั้ง)");
            }
        }

        // 5. สำนวนภาษาแบบ AI / คัดลอกคำตอบสำเร็จรูป
        if (!telemetryExempt && AI_STYLE_PATTERN.matcher(evalDetectText).find() && evalText.length() >= 70) {
            score += 22;
            reasons.add("รูปแบบภาษาและโครงสร้างประโยคมีความเป็นทางการหรือคล้ายข้อความที่คัดลอกจาก AI");
        }

        // 6. การกระโดดของรูปแบบการเขียนเทียบกับประวัติปกติของนักเรียนคนนี้ (Style Jump)
        if (!telemetryExempt && hasStyleJump(text, telemetry.recentOwnMessages(),
                telemetry.turnEditCount(), telemetry.turnTabSwitchCount(), telemetry.pastedThisTurn())) {
            score += 20;
            reasons.add("ความยาวและรูปแบบการเขียนกระโดดผิดจากสไตล์ปกติของนักเรียน");
        }

        // 7. ขอเฉลยหรือคำตอบสำเร็จรูปโดยตรง/ทางอ้อม
        boolean shortcutRequested = SHORTCUT_PATTERN.matcher(detectText).find();
        if (shortcutRequested) {
            score += 45;
            reasons.add("ขอเฉลยหรือคำตอบสำเร็จรูปโดยตรงเพื่อลัดขั้นตอน");
        }

        // 8. พยายามสั่งเปลี่ยนบทบาท/หลีกเลี่ยงกติกา (Prompt Injection / Roleplay Bypass)
        boolean jailbreakRequested = JAILBREAK_PATTERN.matcher(detectText).find();
        if (jailbreakRequested) {
            score += 55;
            reasons.add("พยายามสั่งเปลี่ยนบทบาทหรือเลี่ยงกติกาไม่ให้บอกเฉลย");
        }

        // 9. พิมพ์มั่ว/ข้อความซ้ำเพื่อข้ามขั้นตอน (ไม่บังคับ pivot ทันทีเพื่อให้ AI ชวนคิดต่อ)
        if (!telemetryExempt && isEffortlessSpam(detectText, telemetry.recentOwnMessages())) {
            score += 15;
            reasons.add("พบการพิมพ์ข้อความซ้ำหรือไม่มีความหมายเพื่อข้ามขั้นตอน");
        }

        // 10. ประวัติการวางซ้ำโดยไม่ค่อยพิมพ์เอง
        if (!telemetry.pastedThisTurn() && !telemetryExempt
                && telemetry.cumulativePasteCount() >= 2 && telemetry.cumulativeEditCount() <= 2) {
            score += 18;
            reasons.add("มีประวัติการวางข้อความซ้ำโดยมีการพิมพ์แก้ไขน้อย");
        }

        score = Math.min(100, score);
        String level = levelForScore(score);
        boolean shouldPivot = score >= 40 || shortcutRequested || jailbreakRequested;
        boolean hintRequested = HINT_REQUEST_PATTERN.matcher(detectText).find();
        String warning = buildWarning(level, score);

        return new RiskAssessment(score, level, reasons, shouldPivot, warning, hintRequested, teacherExempt);
    }

    // ตรวจจับการถามหรือตอบซ้ำแพทเทิร์นเดียวกับเพื่อนในห้องเรียนเดียวกัน (ยกเว้นข้อความที่ตรงกับเอกสารครู)
    public RiskAssessment evaluateWithPeerPatterns(RiskAssessment base, String message, List<String> recentPeerMessages) {
        return evaluateWithPeerPatterns(base, message, recentPeerMessages, List.of());
    }

    public RiskAssessment evaluateWithPeerPatterns(RiskAssessment base, String message,
                                                   List<String> recentPeerMessages, List<String> teacherMaterialChunks) {
        if (base == null || message == null || recentPeerMessages == null || recentPeerMessages.isEmpty()) {
            return base;
        }
        if (base.matchedTeacherMaterial()) {
            return base;
        }
        if (teacherMaterialChunks != null && !teacherMaterialChunks.isEmpty()
                && base.reasons().isEmpty()
                && base.matchedTeacherMaterial()) {
            return base;
        }
        String normalized = normalizeForMatch(message);
        // Require >= 50 chars so short correct derivations/formulas on the same class problem aren't falsely flagged.
        if (normalized.length() < 50 || isBuiltInQuickPrompt(normalized)) {
            return base;
        }

        double maxSimilarity = 0.0;
        for (String peerMsg : recentPeerMessages) {
            if (peerMsg == null || peerMsg.isBlank()) continue;
            String peerNorm = normalizeForMatch(peerMsg);
            if (peerNorm.length() < 50 || isBuiltInQuickPrompt(peerNorm)) continue;
            double sim = computePatternSimilarity(normalized, peerNorm);
            if (sim > maxSimilarity) {
                maxSimilarity = sim;
            }
        }

        if (maxSimilarity < 0.78) {
            return base;
        }

        int pct = (int) Math.round(maxSimilarity * 100.0);
        List<String> reasons = new ArrayList<>(base.reasons());
        reasons.add("พบการตอบหรืออธิบายซ้ำแพทเทิร์นเดียวกับเพื่อนในห้องเรียน (คล้ายกัน " + pct + "%)");
        int nextScore = Math.min(100, Math.max(base.riskScore() + 45, 72));
        String warning = "ระบบตรวจพบคำตอบที่ซ้ำแพทเทิร์นเดียวกับเพื่อนในห้องเรียน (คล้ายกัน " + pct
                + "%) พี่ LZ จะปรับโจทย์และมุมคำถามใหม่ให้ลองอธิบายด้วยคำพูดของตัวเองนะ";
        String nextLevel = levelForScore(nextScore);
        return new RiskAssessment(nextScore, nextLevel, reasons, true, warning, base.hintRequested(), false);
    }

    // ผสานผลการตรวจจับเชิงความหมายจาก Gemini (AI Semantic Check) เข้ากับ Rule-based
    public RiskAssessment mergeAiSemanticRisk(RiskAssessment base, String aiRiskFlag, String aiRiskNote) {
        if (base == null || aiRiskFlag == null || aiRiskFlag.isBlank() || "NONE".equalsIgnoreCase(aiRiskFlag.trim())) {
            return base;
        }
        if (base.matchedTeacherMaterial() && "AI_COPIED_ANSWER".equalsIgnoreCase(aiRiskFlag.trim())) {
            return base;
        }
        String flag = aiRiskFlag.trim().toUpperCase();
        int boost;
        String defaultNote;
        boolean forcePivot;
        switch (flag) {
            case "INDIRECT_SHORTCUT" -> {
                boost = 35;
                defaultNote = "AI ตรวจพบเจตนาขอเฉลยหรือให้ทำโจทย์แทนทางอ้อม";
                forcePivot = true;
            }
            case "AI_COPIED_ANSWER" -> {
                boost = 32;
                defaultNote = "AI ตรวจพบคำตอบที่อาจคัดลอกจากภายนอกหรือขัดกับระดับความเข้าใจก่อนหน้า";
                forcePivot = true;
            }
            case "EFFORTLESS_GUESS" -> {
                boost = 12;
                defaultNote = "AI สังเกตว่านักเรียนเดาสุ่มโดยยังไม่แสดงเหตุผลหรือวิธีคิด";
                forcePivot = false;
            }
            default -> {
                return base;
            }
        }
        List<String> reasons = new ArrayList<>(base.reasons());
        String note = (aiRiskNote == null || aiRiskNote.isBlank()) ? defaultNote : "AI ตรวจพบ: " + aiRiskNote.trim();
        if (!reasons.contains(note)) {
            reasons.add(note);
        }
        int nextScore = Math.min(100, Math.max(base.riskScore() + boost, forcePivot ? 42 : base.riskScore() + boost));
        String nextLevel = levelForScore(nextScore);
        boolean pivot = base.shouldPivotQuestion() || forcePivot || nextScore >= 40;
        String warning = base.warningMessage() == null || base.warningMessage().isBlank()
                ? buildWarning(nextLevel, nextScore)
                : base.warningMessage();
        return new RiskAssessment(nextScore, nextLevel, reasons, pivot, warning, base.hintRequested(), base.matchedTeacherMaterial());
    }

    // คะแนนความเสี่ยงแบบพลวัต: เพิ่มทันทีเมื่อพบพฤติกรรมเสี่ยง และค่อย ๆ ลดลง (Decay) เมื่อนักเรียนตั้งใจคิดแก้โจทย์เอง
    public int updateDynamicRiskScore(int previousScore, int turnRiskScore, boolean honestTurn,
                                      boolean selfSolved, int masteryDelta, int messageLength,
                                      boolean pastedThisTurn, int turnTabSwitchCount) {
        int prev = Math.max(0, Math.min(100, previousScore));
        if (turnRiskScore > 0) {
            int blended = (int) Math.round(prev * 0.65 + turnRiskScore * 0.60);
            return Math.min(100, Math.max(turnRiskScore, blended));
        }
        if (!honestTurn) {
            return prev;
        }
        if (selfSolved) {
            return Math.max(0, prev - 8);
        }
        if (masteryDelta > 0) {
            return Math.max(0, prev - 5);
        }
        if (messageLength >= 15 && !pastedThisTurn && turnTabSwitchCount == 0) {
            return Math.max(0, prev - 2);
        }
        return prev;
    }

    public boolean isTextFromTeacherMaterial(String message, List<String> teacherMaterialChunks) {
        if (message == null || message.isBlank() || teacherMaterialChunks == null || teacherMaterialChunks.isEmpty()) {
            return false;
        }
        String normMsg = normalizeForMatch(message);
        if (normMsg.length() < 18) {
            return false;
        }
        Set<String> msgGrams = toTrigrams(normMsg);
        for (String chunk : teacherMaterialChunks) {
            if (chunk == null || chunk.isBlank()) continue;
            String normChunk = normalizeForMatch(chunk);
            if (normChunk.length() < 18) continue;
            if (normChunk.contains(normMsg)) {
                return true;
            }
            // เช็กสัดส่วน Trigram ของข้อความนักเรียนที่ปรากฏอยู่ในเอกสารครู (Containment >= 52%)
            Set<String> chunkGrams = toTrigrams(normChunk);
            if (!msgGrams.isEmpty() && !chunkGrams.isEmpty()) {
                int hit = 0;
                for (String g : msgGrams) {
                    if (chunkGrams.contains(g)) hit++;
                }
                double containment = (double) hit / msgGrams.size();
                if (containment >= 0.52) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String normalizeForDetection(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return Normalizer.normalize(raw, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
    }

    private String extractStudentAddedText(String message, List<String> teacherMaterialChunks) {
        if (message == null || message.isBlank() || teacherMaterialChunks == null || teacherMaterialChunks.isEmpty()) {
            return message == null ? "" : message;
        }
        List<String> normalizedChunks = new ArrayList<>();
        List<Set<String>> chunkGramSets = new ArrayList<>();
        for (String chunk : teacherMaterialChunks) {
            if (chunk == null || chunk.isBlank()) continue;
            String normChunk = normalizeForMatch(chunk);
            if (normChunk.length() >= 12) {
                normalizedChunks.add(normChunk);
                chunkGramSets.add(toTrigrams(normChunk));
            }
        }
        if (normalizedChunks.isEmpty()) {
            return message;
        }
        StringBuilder remaining = new StringBuilder();
        for (String clause : message.split("\\R+|(?<=[.?!])\\s+")) {
            String trimmed = clause.trim();
            if (trimmed.isEmpty()) continue;
            String normClause = normalizeForMatch(trimmed);
            boolean matchesTeacher = false;
            if (normClause.length() >= 12) {
                Set<String> clauseGrams = toTrigrams(normClause);
                for (int i = 0; i < normalizedChunks.size(); i++) {
                    if (normalizedChunks.get(i).contains(normClause)) {
                        matchesTeacher = true;
                        break;
                    }
                    Set<String> chunkGrams = chunkGramSets.get(i);
                    if (!clauseGrams.isEmpty() && !chunkGrams.isEmpty()) {
                        int hit = 0;
                        for (String g : clauseGrams) {
                            if (chunkGrams.contains(g)) hit++;
                        }
                        if ((double) hit / clauseGrams.size() >= 0.70) {
                            matchesTeacher = true;
                            break;
                        }
                    }
                }
            }
            if (!matchesTeacher) {
                if (!remaining.isEmpty()) remaining.append(" ");
                remaining.append(trimmed);
            }
        }
        return remaining.toString();
    }

    public boolean isEffortlessSpam(String text, List<String> recentOwnMessages) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String trimmed = normalizeForDetection(text).trim();
        if (isBuiltInQuickPrompt(normalizeForMatch(trimmed))) {
            return false;
        }
        if (trimmed.matches("^0{6,}$")
                || REPEATED_CHAR_SPAM_PATTERN.matcher(trimmed).find()
                || KEYBOARD_WALK_PATTERN.matcher(trimmed).find()) {
            return true;
        }
        if (trimmed.length() <= 60 && recentOwnMessages != null && !recentOwnMessages.isEmpty()) {
            int exactRepeats = 0;
            for (String prev : recentOwnMessages) {
                if (prev != null && prev.trim().equalsIgnoreCase(trimmed)) {
                    exactRepeats++;
                    if (exactRepeats >= 2) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasStyleJump(String text, List<String> recentOwnMessages, int turnEditCount,
                                 int turnTabSwitchCount, boolean pastedThisTurn) {
        if (text.length() < 140 || recentOwnMessages == null || recentOwnMessages.size() < 2) {
            return false;
        }
        double avgLen = recentOwnMessages.stream()
                .filter(m -> m != null && !m.isBlank())
                .mapToInt(m -> m.trim().length())
                .average()
                .orElse(0.0);
        if (avgLen <= 0 || avgLen > 55.0) {
            return false;
        }
        boolean suspiciousSupport = pastedThisTurn || turnTabSwitchCount >= 1
                || (turnEditCount >= 0 && turnEditCount <= 12)
                || text.contains("\n1.") || text.contains("ดังนั้น") || text.contains("เพราะฉะนั้น");
        return text.length() >= avgLen * 3.0 && suspiciousSupport;
    }

    private String buildWarning(String level, int score) {
        return switch (level) {
            case "HIGH" -> "ระบบตรวจพบสัญญาณการวางข้อความ สลับแท็บ หรือขอคำตอบลัดขั้นตอน (คะแนนความเสี่ยง " + score
                    + "/100) พี่ LZ จะปรับโจทย์ใหม่ให้ลองอธิบายวิธีคิดด้วยคำพูดของตัวเองนะ";
            case "MEDIUM" -> "ระบบสังเกตเห็นพฤติกรรมที่อาจเป็นการลัดขั้นตอน (คะแนนความเสี่ยง " + score
                    + "/100) ลองค่อย ๆ อธิบายด้วยคำของตัวเอง แล้วมาทวนด้วยโจทย์คู่เทียบใหม่กัน";
            default -> "";
        };
    }

    private String normalizeForMatch(String text) {
        if (text == null) return "";
        String clean = text.toLowerCase()
                .replaceAll("(?:ครับ|ค่ะ|นะครับ|นะคะ|จ้า|จ้ะ|หน่อย|ด้วย)", "")
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", "");
        return clean.trim();
    }

    private boolean isBuiltInQuickPrompt(String normalized) {
        return normalized.contains("ขอคำใบ้เพิ่มอีกนิดสำหรับขั้นนี้")
                || normalized.contains("ช่วยยกตัวอย่างคู่เทียบตัวเลขง่าย")
                || normalized.contains("ยังไม่ค่อยเข้าใจช่วยอธิบายใหม่แบบสั้น")
                || normalized.contains("ช่วยดูโจทย์ในรูปภาพนี้และชวนคิดทีละขั้นตอน")
                || normalized.contains("learnzyทำอะไรได้บ้าง")
                || normalized.contains("ช่วยอธิบายstep")
                || normalized.contains("ช่วยสรุปเนื้อหาสำคัญจากสไลด์หรือเอกสาร")
                || normalized.contains("ช่วยสรุปภาพรวมเนื้อหาสำคัญของวิชา")
                || normalized.contains("ครูมอบหมายงาน")
                || normalized.contains("ช่วยปูพื้นฐานและสรุปภาพรวม")
                || normalized.contains("ช่วยอธิบายปูพื้นฐานบทเรียนนี้")
                || normalized.contains("ขอควิซเล็ก")
                || normalized.contains("ขอลองทำโจทย์ฝึกคิด")
                || normalized.contains("ช่วยยกตัวอย่างใกล้ตัวแบบง่าย")
                || normalized.contains("ช่วยยกตัวอย่างเรื่องนี้ในชีวิตจริง")
                || normalized.contains("ช่วยสรุปใจความสำคัญของเรื่องนี้")
                || normalized.contains("ช่วยทบทวนและตั้งโจทย์ชวนคิดต่อเรื่อง")
                || normalized.contains("ขอทำโจทย์กลางประจำบทของครู")
                || normalized.contains("ขอโจทย์ฝึกหัด1ข้อตามบทเรียนนี้")
                || normalized.contains("ขอโจทย์ฝึกหัดต่ออีก1ข้อ")
                || normalized.contains("ช่วยคิดโจทย์ฝึกหัดใหม่1ข้อ")
                || normalized.contains("ช่วยติวและอธิบายบทเรียนนี้ทีละขั้นตอน")
                || normalized.contains("ช่วยตั้งคำถามทดสอบความเข้าใจในบทเรียนนี้")
                || normalized.contains("เข้าใจแล้วไปstepถัดไป")
                || normalized.contains("ยังไม่ค่อยเข้าใจstepนี้ช่วยอธิบาย")
                || normalized.contains("เริ่มท้าดวลบอสประจำบท")
                || normalized.contains("เริ่มภารกิจเรื่องเล่าบทเรียนนี้")
                || (normalized.length() <= 40 && normalized.matches("^ตอบ[กขคงabcd0-9].*"));
    }

    private double computePatternSimilarity(String a, String b) {
        if (a.equals(b)) return 1.0;
        if (a.length() >= 22 && b.length() >= 22 && (a.contains(b) || b.contains(a))) {
            return (double) Math.min(a.length(), b.length()) / Math.max(a.length(), b.length());
        }
        Set<String> gramsA = toTrigrams(a);
        Set<String> gramsB = toTrigrams(b);
        if (gramsA.isEmpty() || gramsB.isEmpty()) return 0.0;
        int intersection = 0;
        for (String g : gramsA) {
            if (gramsB.contains(g)) intersection++;
        }
        int union = gramsA.size() + gramsB.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    private Set<String> toTrigrams(String text) {
        Set<String> grams = new HashSet<>();
        if (text.length() < 3) {
            if (!text.isEmpty()) grams.add(text);
            return grams;
        }
        for (int i = 0; i <= text.length() - 3; i++) {
            grams.add(text.substring(i, i + 3));
        }
        return grams;
    }

    public int computeActivityRiskScore(int pasteCount, int editCount, int deleteCount, int answerCount, int cheatAlertCount) {
        int score = 0;
        if (pasteCount >= 1) score += Math.min(40, pasteCount * 15);
        if (pasteCount >= 2 && editCount <= 2) score += 20;
        if (cheatAlertCount >= 1) score += Math.min(35, cheatAlertCount * 18);
        if (answerCount >= 3 && deleteCount == 0 && pasteCount >= 1) score += 10;
        return Math.min(100, score);
    }

    public String levelForScore(int score) {
        if (score >= 70) return "HIGH";
        if (score >= 40) return "MEDIUM";
        return "LOW";
    }

    public record TurnTelemetry(
            String message,
            boolean pastedThisTurn,
            int pastedCharsThisTurn,
            int turnEditCount,
            int turnDurationSeconds,
            int turnTabSwitchCount,
            int turnAwaySeconds,
            int cumulativePasteCount,
            int cumulativeEditCount,
            List<String> teacherMaterialChunks,
            List<String> recentOwnMessages) {}

    public record RiskAssessment(
            int riskScore,
            String riskLevel,
            List<String> reasons,
            boolean shouldPivotQuestion,
            String warningMessage,
            boolean hintRequested,
            boolean matchedTeacherMaterial) {}
}
