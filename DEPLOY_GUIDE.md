# คู่มือ Deploy ระบบ Learnzy ผ่าน GitHub (Vercel + Render + Cloud MySQL)

ระบบแบ่งการ Deploy ออกเป็น **3 ส่วน** ที่เชื่อมต่อกับ GitHub โดยตรง (เมื่อ `git push` ระบบจะอัปเดตอัตโนมัติ):

1. **Database (MySQL)** → [Aiven for MySQL (Free Tier)](https://aiven.io/) หรือ [TiDB Cloud Serverless](https://tidbcloud.com/) หรือ [Railway MySQL](https://railway.app/)
2. **Backend (`LearnZy`)** → [Render](https://render.com/) (Docker / Java 21)
3. **Frontend (`learnzy-frontend`)** → [Vercel](https://vercel.com/) (Next.js)

---

## ขั้นที่ 1: นำโค้ดขึ้น GitHub (แยก 2 Repo หรือ Monorepo ก็ได้)

> **ข้อควรระวัง:** ระบบตั้งค่า `.gitignore` ป้องกันไฟล์ `.env` และ `.env.local` ไว้แล้ว **ห้ามใส่ `GEMINI_API_KEY` หรือรหัสผ่านจริงลงในโค้ดหรือคอมมิตขึ้น GitHub เด็ดขาด**

แนะนำสร้าง **2 GitHub Repositories** (ง่ายต่อการผูก Vercel + Render มากที่สุด):
- `learnzy-backend` → push โฟลเดอร์ `LearnZy`
- `learnzy-frontend` → push โฟลเดอร์ `learnzy-frontend`

*(หากรวมเป็น Monorepo เดียวกัน ให้กำหนด Root Directory เป็น `LearnZy` บน Render และ `learnzy-frontend` บน Vercel)*

---

## ขั้นที่ 2: สร้างฐานข้อมูล MySQL บน Cloud (แนะนำ Aiven Free Tier)

1. สมัครและสร้างบริการ **MySQL (Free Plan)** บน Aiven (เลือก Region ใกล้ไทย เช่น Singapore)
2. จดค่า **Host**, **Port**, **Database Name** (เช่น `defaultdb` หรือสร้าง `learnzy_db`), **User**, **Password**
3. สร้างค่า `DB_URL` ในรูปแบบ JDBC:
   ```text
   jdbc:mysql://<HOST>:<PORT>/<DB_NAME>?useSSL=true&requireSSL=true&serverTimezone=UTC&characterEncoding=UTF-8
   ```
4. *(สำคัญสำหรับอัปโหลดไฟล์ PDF)* หากบริการ MySQL ปรับค่า config ได้ ให้ตั้ง `max_allowed_packet` อย่างน้อย `64M`

---

## ขั้นที่ 3: Deploy Backend (`LearnZy`) บน Render

1. เข้า [Render Dashboard](https://dashboard.render.com/) → กด **New +** → เลือก **Blueprint** (หรือ **Web Service**) แล้วเลือก Repo `learnzy-backend`
   - หากใช้ **Blueprint** ระบบจะอ่านไฟล์ `render.yaml` และ `Dockerfile` ให้อัตโนมัติ พร้อม Health Check ที่ `/actuator/health`
   - หากสร้าง **Web Service** เอง: เลือก Runtime = **Docker**, Health Check Path = `/actuator/health`
2. กรอก Environment Variables ในหน้า Render Dashboard (ดูแม่แบบใน `.env.example`):
   - `DB_URL` = JDBC URL จากขั้นที่ 2
   - `DB_USERNAME` = ชื่อผู้ใช้ MySQL
   - `DB_PASSWORD` = รหัสผ่าน MySQL
   - `GEMINI_API_KEY` = คีย์ Gemini API ของคุณ
   - `LEARNZY_ADMIN_PASSWORD` = รหัสผ่านผู้ดูแลโรงเรียนที่ปลอดภัย (ห้ามใช้ `1234`)
   - `LEARNZY_CORS_ALLOWED_ORIGINS` = ใส่ไว้ก่อนชั่วคราวแล้วค่อยอัปเดตหลังได้โดเมน Vercel เช่น `https://learnzy-frontend.vercel.app`
3. รอ Render Build Docker Image (~3–5 นาที) จนสถานะเป็น **Live**
4. ทดสอบเปิดเบราว์เซอร์ไปที่ `https://<ชื่อ-service-ของคุณ>.onrender.com/actuator/health` → ต้องขึ้น `{"status":"UP"}`

---

## ขั้นที่ 4: Deploy Frontend (`learnzy-frontend`) บน Vercel

1. เข้า [Vercel Dashboard](https://vercel.com/) → กด **Add New... → Project** → เลือก Repo `learnzy-frontend`
2. ในหัวข้อ **Environment Variables** ให้เพิ่ม:
   - `NEXT_PUBLIC_API_URL` = `https://<ชื่อ-service-ของคุณ>.onrender.com/api` *(ต้องลงท้ายด้วย `/api`)*
   - `NEXT_PUBLIC_ENABLE_DEMO_ADMIN` = `false` *(ปิดปุ่มเข้าสู่ระบบผู้ดูแลทดลอง 1 คลิกบน Production)*
3. กด **Deploy** รอ ~1–2 นาที จะได้ลิงก์เช่น `https://learnzy-xxxx.vercel.app`

---

## ขั้นที่ 5: ผูก CORS กลับไปที่ Render และตรวจสอบความเรียบร้อย

1. กลับไปที่ **Render → Environment** แล้วอัปเดต:
   ```text
   LEARNZY_CORS_ALLOWED_ORIGINS=https://learnzy-xxxx.vercel.app
   ```
   (Render จะรีสตาร์ตให้อัตโนมัติ)
2. เปิดหน้าเว็บ Vercel แล้วเช็ก 4 จุดนี้:
   - หน้าแรก (`/`) โหมดผู้เยี่ยมชมถามเกี่ยวกับ Learnzy ได้
   - เข้า `/login` ด้วยบัญชี `admin1` + รหัสผ่านใหม่ที่ตั้งใน `LEARNZY_ADMIN_PASSWORD` ได้ (และต้อง **ไม่มี** ปุ่มทดลอง 1 คลิกโผล่ขึ้นมา)
   - สร้างห้องเรียน/เพิ่มนักเรียน/อัปโหลด PDF ใน `/school` และ `/teacher` ได้
   - นักเรียนเข้าห้องเรียนและแชตสตรีมกับพี่ LZ ได้ปกติ

> **หมายเหตุสำหรับ Render Free Plan:** หากไม่มีคนใช้งานเกิน 15 นาที เซิร์ฟเวอร์จะพักการทำงาน (Sleep) เมื่อเปิดครั้งแรกอาจรอตื่นประมาณ 30–50 วินาที หากต้องการให้เปิดตลอด 24 ชม. สามารถอัปเกรดเป็น Starter Plan หรือย้าย Container เดียวกันไปรันบน Railway/VPS ได้ทันทีโดยไม่ต้องแก้โค้ดครับ
