"use client";

import React, { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import QRCode from "qrcode";
import {
  AuthTokenResponse,
  Enable2faResponse,
  OneTimeTotpSetupDto,
  apiFetch,
  saveSession,
  updateStoredUser,
} from "@/lib/api";
import {
  LivenessChallengeType,
  analyzeVideoFrame,
  computeFaceMatchScore,
  extractFaceDescriptorFromImage,
  generateRandomLivenessChallenges,
  runVietnameseCccdOcr,
} from "@/lib/ekyc";

const CHALLENGE_LABELS: Record<LivenessChallengeType, string> = {
  TURN_LEFT: "👈 Quay mặt từ từ sang TRÁI",
  TURN_RIGHT: "👉 Quay mặt từ từ sang PHẢI",
  BLINK: "😉 Chớp mắt / Nháy mắt 1 lần",
};

export default function LoginPage() {
  const router = useRouter();
  const [mode, setMode] = useState<"login" | "register">("login");

  // Login State
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [showLoginPassword, setShowLoginPassword] = useState(false);
  const [captchaCode, setCaptchaCode] = useState("");
  const [captchaInput, setCaptchaInput] = useState("");
  const captchaCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const [loginRequiresOtp, setLoginRequiresOtp] = useState(false);
  const [loginOtpCode, setLoginOtpCode] = useState("");

  // Registration Wizard Step: 1 = CCCD OCR & Form, 2 = Webcam Liveness & Face Match, 3 = One-Time TOTP & Backup Codes
  const [regStep, setRegStep] = useState<1 | 2 | 3>(1);
  const [cccdPreview, setCccdPreview] = useState<string>("");
  const [cccdCroppedFace, setCccdCroppedFace] = useState<string>("");
  const [cccdDescriptor, setCccdDescriptor] = useState<Float32Array | null>(null);
  const [ocrRunning, setOcrRunning] = useState(false);
  const [ocrNote, setOcrNote] = useState("");
  const [emailOtpCode, setEmailOtpCode] = useState("");
  const [emailOtpSent, setEmailOtpSent] = useState(false);
  const [emailOtpVerified, setEmailOtpVerified] = useState(false);
  const [emailOtpSending, setEmailOtpSending] = useState(false);
  const [emailOtpVerifying, setEmailOtpVerifying] = useState(false);
  const [emailOtpMsg, setEmailOtpMsg] = useState("");

  // Form fields (OCR auto-filled & editable)
  const [regUsername, setRegUsername] = useState("");
  const [regPassword, setRegPassword] = useState("");
  const [nationalId, setNationalId] = useState("");
  const [fullName, setFullName] = useState("");
  const [dateOfBirth, setDateOfBirth] = useState("");
  const [phone, setPhone] = useState("");
  const [email, setEmail] = useState("");
  const [address, setAddress] = useState("");

  // Step 2: Active Liveness & Face Match
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const recordedChunksRef = useRef<Blob[]>([]);
  const timerRef = useRef<number | null>(null);

  const [challenges, setChallenges] = useState<LivenessChallengeType[]>([]);
  const [challengeIdx, setChallengeIdx] = useState(0);
  const [livenessPhase, setLivenessPhase] = useState<
    "IDLE" | "CHALLENGING" | "CAPTURING_CENTER" | "DONE"
  >("IDLE");
  const [liveStatusText, setLiveStatusText] = useState("");
  const [liveSelfieDataUrl, setLiveSelfieDataUrl] = useState("");
  const [livenessVideoBase64, setLivenessVideoBase64] = useState("");
  const [faceMatchScore, setFaceMatchScore] = useState<number | null>(null);

  // Step 3: One-Time TOTP QR & Backup Codes (Issue 10)
  const [oneTimeTotp, setOneTimeTotp] = useState<OneTimeTotpSetupDto | null>(null);
  const [totpQrUrl, setTotpQrUrl] = useState("");
  const [totpConfirmCode, setTotpConfirmCode] = useState("");
  const [backupCodes, setBackupCodes] = useState<string[] | null>(null);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [idleNotice, setIdleNotice] = useState(false);

  function generateCaptcha() {
    const chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    let code = "";
    for (let i = 0; i < 6; i++) {
      code += chars.charAt(Math.floor(Math.random() * chars.length));
    }
    setCaptchaCode(code);
    setCaptchaInput("");

    const canvas = captchaCanvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    ctx.clearRect(0, 0, canvas.width, canvas.height);
    ctx.fillStyle = "#ffffff";
    ctx.fillRect(0, 0, canvas.width, canvas.height);

    // Background noise rectangles & lines
    for (let i = 0; i < 8; i++) {
      ctx.strokeStyle = `rgba(180, 140, 110, ${0.35 + Math.random() * 0.35})`;
      ctx.lineWidth = 1;
      ctx.strokeRect(
        Math.random() * canvas.width,
        Math.random() * canvas.height,
        15 + Math.random() * 40,
        10 + Math.random() * 25
      );
    }

    ctx.font = "bold 22px monospace";
    ctx.fillStyle = "#0f172a";
    ctx.textBaseline = "middle";
    for (let i = 0; i < code.length; i++) {
      ctx.save();
      const x = 14 + i * 23;
      const y = canvas.height / 2 + (Math.random() * 6 - 3);
      ctx.translate(x, y);
      ctx.rotate((Math.random() - 0.5) * 0.35);
      ctx.fillText(code[i], 0, 0);
      ctx.restore();
    }
  }

  useEffect(() => {
    if (typeof window !== "undefined") {
      const params = new URLSearchParams(window.location.search);
      if (params.get("reason") === "idle") {
        setIdleNotice(true);
      }
    }
    generateCaptcha();
    return () => stopCamera();
  }, []);

  function stopCamera() {
    if (timerRef.current) {
      window.clearInterval(timerRef.current);
      timerRef.current = null;
    }
    if (recorderRef.current && recorderRef.current.state !== "inactive") {
      try {
        recorderRef.current.stop();
      } catch {
        // ignore
      }
    }
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((t) => t.stop());
      streamRef.current = null;
    }
  }

  async function handleLogin(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    if (!loginRequiresOtp && captchaInput.trim() !== captchaCode) {
      setError("Mã kiểm tra không chính xác, vui lòng thử lại.");
      generateCaptcha();
      return;
    }
    setLoading(true);
    try {
      const auth = await apiFetch<AuthTokenResponse>("/api/v1/auth/login", {
        method: "POST",
        body: JSON.stringify({
          username,
          password,
          otpCode: loginRequiresOtp ? loginOtpCode.trim() : undefined,
        }),
      });
      if (auth.requiresOtp) {
        setLoginRequiresOtp(true);
        setLoading(false);
        return;
      }
      saveSession(auth);
      router.push(auth.user.role === "ADMIN" ? "/admin/account-requests" : "/dashboard");
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Đăng nhập thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleCccdUpload(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file) return;
    setError("");
    setOcrNote("");
    setCccdDescriptor(null);
    setCccdCroppedFace("");
    setNationalId("");
    setFullName("");
    setDateOfBirth("");
    setAddress("");

    const dataUrl = await readFileAsDataUrl(file);
    setCccdPreview(dataUrl);
    setOcrRunning(true);
    setOcrNote("Đang phân tích ảnh chân dung trên CCCD & đọc chữ OCR...");

    try {
      const faceResult = await extractFaceDescriptorFromImage(dataUrl);
      if (!faceResult) {
        setError(
          "Không phát hiện được ảnh chân dung khuôn mặt rõ nét trên ảnh CCCD. Vui lòng chọn ảnh mặt trước CCCD rõ nét."
        );
        setOcrRunning(false);
        setOcrNote("");
        return;
      }
      setCccdDescriptor(faceResult.descriptor);
      setCccdCroppedFace(faceResult.croppedFaceDataUrl);

      try {
        const ocr = await runVietnameseCccdOcr(dataUrl);
        if (ocr.nationalId) setNationalId(ocr.nationalId);
        if (ocr.fullName) setFullName(ocr.fullName);
        if (ocr.dateOfBirth) setDateOfBirth(ocr.dateOfBirth);
        if (ocr.address) setAddress(ocr.address);
        setOcrNote(
          "✓ Đã trích xuất khuôn mặt CCCD & tự động điền thông tin OCR. Vui lòng kiểm tra lại thông tin bên dưới."
        );
      } catch {
        setOcrNote(
          "✓ Đã trích xuất ảnh chân dung CCCD thành công, nhưng không đọc được chữ OCR. Vui lòng thử lại với ảnh rõ nét hơn."
        );
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Lỗi xử lý ảnh CCCD");
    } finally {
      setOcrRunning(false);
    }
  }

  async function handleSendEmailOtp() {
    setError("");
    setEmailOtpMsg("");
    if (!email.trim()) {
      setError("Vui lòng nhập địa chỉ Gmail trước khi gửi mã xác nhận.");
      return;
    }
    setEmailOtpSending(true);
    try {
      await apiFetch("/api/v1/auth/send-email-otp", {
        method: "POST",
        body: JSON.stringify({ email: email.trim() }),
      });
      setEmailOtpSent(true);
      setEmailOtpVerified(false);
      setEmailOtpMsg("Đã gửi mã xác nhận (hiệu lực 5 phút). Kiểm tra log auth-service nếu chưa cấu hình SMTP.");
    } catch (err) {
      setError(err instanceof Error ? err.message : "Không thể gửi mã xác nhận Gmail");
    } finally {
      setEmailOtpSending(false);
    }
  }

  async function handleVerifyEmailOtp() {
    setError("");
    setEmailOtpMsg("");
    if (!emailOtpCode.trim()) {
      setError("Vui lòng nhập mã xác nhận Gmail.");
      return;
    }
    setEmailOtpVerifying(true);
    try {
      await apiFetch("/api/v1/auth/verify-email-otp", {
        method: "POST",
        body: JSON.stringify({ email: email.trim(), code: emailOtpCode.trim() }),
      });
      setEmailOtpVerified(true);
      setEmailOtpMsg("✓ Gmail đã được xác nhận thành công.");
    } catch (err) {
      setEmailOtpVerified(false);
      setError(err instanceof Error ? err.message : "Mã xác nhận Gmail không đúng hoặc đã hết hạn");
    } finally {
      setEmailOtpVerifying(false);
    }
  }

  async function handleProceedToStep2(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    if (!phone.trim()) {
      setError("Vui lòng nhập số điện thoại và xác nhận mã OTP trước khi đăng ký.");
      return;
    }
    if (!/^\d{9,12}$/.test(nationalId.trim())) {
      setError("Số CCCD/CMND phải gồm từ 9 đến 12 chữ số.");
      return;
    }
    if (regPassword.length < 6) {
      setError("Mật khẩu phải từ 6 ký tự trở lên.");
      return;
    }
    setLoading(true);
    try {
      const auth = await apiFetch<AuthTokenResponse>("/api/v1/auth/register", {
        method: "POST",
        body: JSON.stringify({
          username: regUsername.trim(),
          password: regPassword,
          nationalId: nationalId.trim(),
          fullName: fullName.trim(),
          dateOfBirth: dateOfBirth || null,
          phone: phone.trim(),
          email: email.trim() || null,
          address: address.trim() || null,
          requestPaymentAccount: true,
        }),
      });
      saveSession(auth);
      if (auth.oneTimeTotpSetup) {
        setOneTimeSetup(auth.oneTimeTotpSetup);
        setRegStep(3);
      } else {
        router.push("/dashboard");
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Đăng ký thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function startLivenessCamera() {
    setError("");
    setFaceMatchScore(null);
    setLiveSelfieDataUrl("");
    setLivenessVideoBase64("");

    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { width: 480, height: 360, facingMode: "user" },
        audio: false,
      });
      streamRef.current = stream;
      if (videoRef.current) {
        videoRef.current.srcObject = stream;
        await videoRef.current.play();
      }

      // Start low-bitrate MediaRecorder for encrypted liveness video storage (Issue 9)
      recordedChunksRef.current = [];
      const mime = MediaRecorder.isTypeSupported("video/webm;codecs=vp8")
        ? "video/webm;codecs=vp8"
        : "video/webm";
      const rec = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 220000 });
      rec.ondataavailable = (ev) => {
        if (ev.data && ev.data.size > 0) recordedChunksRef.current.push(ev.data);
      };
      rec.start(300);
      recorderRef.current = rec;

      const randomSeq = generateRandomLivenessChallenges();
      setChallenges(randomSeq);
      setChallengeIdx(0);
      setLivenessPhase("CHALLENGING");
      setLiveStatusText(CHALLENGE_LABELS[randomSeq[0]]);

      let currentStep = 0;
      let baselineMaxEar = 0.28;
      let busy = false;

      timerRef.current = window.setInterval(async () => {
        if (busy || !videoRef.current) return;
        busy = true;
        try {
          if (currentStep < randomSeq.length) {
            const metrics = await analyzeVideoFrame(videoRef.current, false);
            if (!metrics.detected) {
              setLiveStatusText("⚠ Đưa khuôn mặt vào chính giữa khung hình...");
              return;
            }
            if (metrics.ear > baselineMaxEar) baselineMaxEar = metrics.ear;

            const target = randomSeq[currentStep];
            setLiveStatusText(`Thử thách ${currentStep + 1}/3: ${CHALLENGE_LABELS[target]}`);

            // Mirrored selfie camera: user turning head to THEIR left yields yawRatio > 0.60; right yields < 0.40
            const passed =
              (target === "TURN_LEFT" && metrics.yawRatio > 0.59) ||
              (target === "TURN_RIGHT" && metrics.yawRatio < 0.41) ||
              (target === "BLINK" && metrics.ear < Math.max(0.24, baselineMaxEar * 0.84));

            if (passed) {
              currentStep++;
              setChallengeIdx(currentStep);
              if (currentStep >= randomSeq.length) {
                setLivenessPhase("CAPTURING_CENTER");
                setLiveStatusText("🎯 Tuyệt vời! Giờ hãy nhìn thẳng vào chính giữa camera...");
              }
            }
          } else {
            // Final step: capture centered frontal frame & compute 128-D face match against CCCD
            const metrics = await analyzeVideoFrame(videoRef.current, true);
            if (
              metrics.detected &&
              metrics.descriptor &&
              metrics.yawRatio >= 0.42 &&
              metrics.yawRatio <= 0.58
            ) {
              const canvas = document.createElement("canvas");
              canvas.width = videoRef.current.videoWidth || 480;
              canvas.height = videoRef.current.videoHeight || 360;
              const ctx = canvas.getContext("2d");
              if (ctx) ctx.drawImage(videoRef.current, 0, 0, canvas.width, canvas.height);
              const selfieUrl = canvas.toDataURL("image/jpeg", 0.85);
              setLiveSelfieDataUrl(selfieUrl);

              if (cccdDescriptor) {
                const score = computeFaceMatchScore(cccdDescriptor, metrics.descriptor);
                setFaceMatchScore(score);
              }

              // Finalize liveness video blob
              if (recorderRef.current && recorderRef.current.state !== "inactive") {
                recorderRef.current.onstop = async () => {
                  const blob = new Blob(recordedChunksRef.current, { type: "video/webm" });
                  const videoUrl = await readFileAsDataUrl(blob);
                  setLivenessVideoBase64(videoUrl);
                };
                recorderRef.current.stop();
              }

              setLivenessPhase("DONE");
              setLiveStatusText("✓ Đã hoàn tất kiểm tra cử động & đối chiếu khuôn mặt!");
              stopCamera();
            }
          }
        } finally {
          busy = false;
        }
      }, 100);
    } catch (err: unknown) {
      setError(
        "Không thể truy cập Camera để xác thực khuôn mặt: " +
        (err instanceof Error ? err.message : "Vui lòng cấp quyền Camera trên trình duyệt")
      );
    }
  }

  async function handleCompleteRegistration() {
    if (!liveSelfieDataUrl || faceMatchScore === null) {
      setError("Vui lòng hoàn tất quay xác thực khuôn mặt trước.");
      return;
    }
    setError("");
    setLoading(true);
    try {
      const auth = await apiFetch<AuthTokenResponse>("/api/v1/auth/register", {
        method: "POST",
        body: JSON.stringify({
          username: regUsername.trim(),
          password: regPassword,
          nationalId: nationalId.trim(),
          fullName: fullName.trim(),
          dateOfBirth: dateOfBirth || null,
          phone: phone.trim() || null,
          email: email.trim() || null,
          address: address.trim() || null,
          cccdFrontBase64: cccdPreview,
          liveSelfieBase64: liveSelfieDataUrl,
          livenessVideoBase64: livenessVideoBase64 || null,
          faceMatchScore,
          livenessActions: challenges.join(","),
          requestPaymentAccount: true,
        }),
      });
      saveSession(auth);

      if (auth.oneTimeTotpSetup) {
        setOneTimeTotp(auth.oneTimeTotpSetup);
        const qr = await QRCode.toDataURL(auth.oneTimeTotpSetup.otpAuthUri, {
          width: 210,
          margin: 1,
        });
        setTotpQrUrl(qr);
        setRegStep(3);
      } else {
        router.push("/dashboard");
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Đăng ký thất bại");
    } finally {
      setLoading(false);
    }
  }

  async function handleConfirmOneTimeTotp(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    setLoading(true);
    try {
      const res = await apiFetch<Enable2faResponse>("/api/v1/auth/2fa/enable", {
        method: "POST",
        body: JSON.stringify({ otpCode: totpConfirmCode.trim() }),
      });
      updateStoredUser(res.user);
      setBackupCodes(res.oneTimeBackupCodes);
      // Clear secret from browser memory immediately after confirmation!
      setOneTimeTotp(null);
      setTotpQrUrl("");
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Mã TOTP không chính xác");
    } finally {
      setLoading(false);
    }
  }

  function downloadBackupCodesTxt() {
    if (!backupCodes) return;
    const text =
      `MINI-BANKING — 8 MÃ DỰ PHÒNG 2FA (MỖI MÃ CHỈ DÙNG ĐƯỢC 1 LẦN)\n` +
      `Tài khoản: ${regUsername}\n` +
      `--------------------------------------------------\n` +
      backupCodes.join("\n") +
      `\n`;
    const blob = new Blob([text], { type: "text/plain;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `minibanking_backup_codes_${regUsername}.txt`;
    a.click();
    URL.revokeObjectURL(url);
  }

  function fillDemo(u: string, p: string) {
    setMode("login");
    setUsername(u);
    setPassword(p);
    setError("");
  }

  return (
    <div className="flex min-h-screen items-center justify-center bg-gradient-to-br from-slate-900 via-blue-950 to-slate-900 p-4">
      <div
        className={`w-full ${mode === "register" ? "max-w-2xl" : "max-w-md"
          } rounded-3xl bg-white p-8 shadow-2xl transition-all`}
      >
        <div className="text-center">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-blue-600 text-xl font-bold text-white shadow-lg">
            MB
          </div>
          <h1 className="mt-3 text-2xl font-bold text-slate-900">Mini-Banking Core</h1>
          <p className="mt-1 text-sm text-slate-500">
            Ngân hàng Số Sổ cái Ghi kép • Định danh eKYC & Bảo mật TOTP
          </p>
        </div>

        {regStep !== 3 && (
          <div className="mt-6 grid grid-cols-2 rounded-xl bg-slate-100 p-1">
            <button
              type="button"
              onClick={() => {
                stopCamera();
                setMode("login");
                setError("");
              }}
              className={`rounded-lg py-2 text-sm font-semibold transition ${mode === "login" ? "bg-white text-slate-900 shadow-xs" : "text-slate-600"
                }`}
            >
              Đăng nhập
            </button>
            <button
              type="button"
              onClick={() => {
                setMode("register");
                setRegStep(1);
                setError("");
              }}
              className={`rounded-lg py-2 text-sm font-semibold transition ${mode === "register" ? "bg-white text-slate-900 shadow-xs" : "text-slate-600"
                }`}
            >
              Đăng ký mới (eKYC)
            </button>
          </div>
        )}

        {/* LOGIN TAB */}
        {mode === "login" && (
          <>
            <form onSubmit={handleLogin} className="mt-6 space-y-4">
              <div>
                <label className="block text-xs font-semibold text-slate-600">Tên đăng nhập / Số tài khoản</label>
                <input
                  type="text"
                  required
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="Nhập username hoặc số tài khoản"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2.5 text-sm text-slate-900 focus:border-blue-600 focus:outline-none"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-600">Mật khẩu</label>
                <div className="relative mt-1">
                  <input
                    type={showLoginPassword ? "text" : "password"}
                    required
                    disabled={loginRequiresOtp}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="••••••••"
                    className="w-full rounded-xl border border-slate-300 px-3.5 py-2.5 pr-10 text-sm text-slate-900 focus:border-blue-600 focus:outline-none disabled:bg-slate-100"
                  />
                  <button
                    type="button"
                    tabIndex={-1}
                    onClick={() => setShowLoginPassword((prev) => !prev)}
                    title={showLoginPassword ? "Ẩn mật khẩu" : "Hiện mật khẩu"}
                    className="absolute inset-y-0 right-0 flex items-center pr-3 text-slate-500 hover:text-slate-800"
                  >
                    {showLoginPassword ? (
                      <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={1.8}>
                        <path strokeLinecap="round" strokeLinejoin="round" d="M3.98 8.223A10.477 10.477 0 001.934 12C3.226 16.338 7.244 19.5 12 19.5c.993 0 1.953-.138 2.863-.395M6.228 6.228A10.45 10.45 0 0112 4.5c4.756 0 8.773 3.162 10.065 7.498a10.523 10.523 0 01-4.293 5.774M6.228 6.228L3 3m3.228 3.228l3.65 3.65m7.894 7.894L21 21m-3.228-3.228l-3.65-3.65m0 0a3 3 0 10-4.243-4.243m4.242 4.242L9.88 9.88" />
                      </svg>
                    ) : (
                      <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={1.8}>
                        <path strokeLinecap="round" strokeLinejoin="round" d="M2.036 12.322a1.012 1.012 0 010-.639C3.423 7.51 7.36 4.5 12 4.5c4.638 0 8.573 3.007 9.963 7.178.07.207.07.431 0 .639C20.577 16.49 16.64 19.5 12 19.5c-4.638 0-8.573-3.007-9.963-7.178z" />
                        <path strokeLinecap="round" strokeLinejoin="round" d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" />
                      </svg>
                    )}
                  </button>
                </div>
              </div>

              {!loginRequiresOtp && (
                <div className="flex items-center gap-2.5">
                  <canvas
                    ref={captchaCanvasRef}
                    width={156}
                    height={44}
                    className="shrink-0 rounded-lg border border-slate-300 bg-white"
                  />
                  <input
                    type="text"
                    required
                    maxLength={6}
                    value={captchaInput}
                    onChange={(e) => setCaptchaInput(e.target.value)}
                    placeholder="NHẬP MÃ KIỂM TRA"
                    className="min-w-0 flex-1 rounded-xl border border-slate-300 px-3 py-2.5 text-sm text-slate-900 placeholder:text-xs placeholder:text-slate-400 focus:border-blue-600 focus:outline-none"
                  />
                  <button
                    type="button"
                    onClick={generateCaptcha}
                    title="Đổi mã kiểm tra khác"
                    className="shrink-0 rounded-xl p-2 text-blue-600 hover:bg-blue-50"
                  >
                    <svg className="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2.2}>
                      <path strokeLinecap="round" strokeLinejoin="round" d="M4 4v5h.582m15.356 2A8.001 8.001 0 004.582 9m0 0H9m11 11v-5h-.581m0 0a8.003 8.003 0 01-15.357-2m15.357 2H15" />
                    </svg>
                  </button>
                </div>
              )}

              {loginRequiresOtp && (
                <div className="rounded-2xl border border-blue-200 bg-blue-50/70 p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <label className="block text-xs font-bold text-blue-900">
                      Mã OTP từ Google Authenticator (hoặc Mã dự phòng) *
                    </label>
                    <button
                      type="button"
                      onClick={() => {
                        setLoginRequiresOtp(false);
                        setLoginOtpCode("");
                        setError("");
                      }}
                      className="text-xs font-semibold text-slate-500 hover:underline"
                    >
                      Đổi tài khoản
                    </button>
                  </div>
                  <input
                    type="text"
                    required
                    autoFocus
                    maxLength={9}
                    value={loginOtpCode}
                    onChange={(e) => setLoginOtpCode(e.target.value.toUpperCase().replace(/[^A-Z0-9-]/g, ""))}
                    placeholder="Nhập 6 số TOTP hoặc XXXX-XXXX"
                    className="w-full rounded-xl border border-blue-300 bg-white px-3.5 py-2.5 text-center font-mono text-lg font-bold tracking-[0.2em] text-slate-900 focus:border-blue-600 focus:outline-none"
                  />
                </div>
              )}

              {idleNotice && (
                <div className="rounded-xl bg-amber-50 border border-amber-200 px-3.5 py-2.5 text-sm text-amber-800">
                  Phiên làm việc đã tự động đăng xuất do không có thao tác trong 5 phút. Vui lòng đăng nhập lại.
                </div>
              )}

              {error && (
                <div className="rounded-xl bg-red-50 border border-red-200 px-3.5 py-2.5 text-sm text-red-700">
                  {error}
                </div>
              )}

              <button
                type="submit"
                disabled={loading}
                className="w-full rounded-xl bg-blue-600 py-3 text-sm font-semibold text-white shadow hover:bg-blue-700 disabled:opacity-50"
              >
                {loading
                  ? "Đang xử lý..."
                  : loginRequiresOtp
                    ? "Xác nhận OTP & Đăng nhập"
                    : "Đăng nhập vào hệ thống"}
              </button>
            </form>
          </>
        )}

        {/* REGISTER STEP 1: CCCD OCR + FORM */}
        {mode === "register" && regStep === 1 && (
          <form onSubmit={handleProceedToStep2} className="mt-6 space-y-4">
            <div className="rounded-2xl border-2 border-dashed border-blue-300 bg-blue-50/50 p-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <div className="text-sm font-bold text-blue-950">
                    Bước 1/3: Tải ảnh mặt trước CCCD để đọc OCR tự động
                  </div>
                  <div className="text-xs text-slate-600 mt-0.5">
                    Hệ thống trích xuất ảnh chân dung gốc & tự điền thông tin để bạn kiểm tra lại.
                  </div>
                </div>
                <label className="cursor-pointer rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white hover:bg-blue-700">
                  {ocrRunning ? "Đang đọc OCR..." : "Chọn ảnh CCCD"}
                  <input
                    type="file"
                    accept="image/*"
                    onChange={handleCccdUpload}
                    className="hidden"
                    disabled={ocrRunning}
                  />
                </label>
              </div>

              {cccdPreview && (
                <div className="mt-3 flex items-center gap-4">
                  <img
                    src={cccdPreview}
                    alt="CCCD Preview"
                    className="h-24 w-38 rounded-lg border border-slate-300 object-cover"
                  />
                  {cccdCroppedFace && (
                    <div className="flex items-center gap-2">
                      <img
                        src={cccdCroppedFace}
                        alt="CCCD Portrait"
                        className="h-16 w-16 rounded-full border-2 border-emerald-500 object-cover"
                      />
                      <span className="text-xs font-semibold text-emerald-700">
                        Chân dung CCCD hợp lệ
                      </span>
                    </div>
                  )}
                </div>
              )}

              {ocrNote && (
                <div className="mt-2 text-xs font-medium text-blue-800">{ocrNote}</div>
              )}
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label className="block text-xs font-semibold text-slate-600">
                  Tên đăng nhập *
                </label>
                <input
                  type="text"
                  required
                  value={regUsername}
                  onChange={(e) => setRegUsername(e.target.value)}
                  placeholder="nguyenvana"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Mật khẩu *</label>
                <input
                  type="password"
                  required
                  minLength={6}
                  value={regPassword}
                  onChange={(e) => setRegPassword(e.target.value)}
                  placeholder="Tối thiểu 6 ký tự"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">
                  Số CCCD / CMND (OCR) *
                </label>
                <input
                  type="text"
                  required
                  readOnly
                  value={nationalId}
                  onChange={(e) => setNationalId(e.target.value.replace(/\D/g, ""))}
                  placeholder=""
                  className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 font-mono text-sm text-slate-600 cursor-not-allowed"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">
                  Họ và tên (OCR) *
                </label>
                <input
                  type="text"
                  required
                  readOnly
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                  placeholder="NGUYỄN VĂN A"
                  className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">
                  Ngày sinh (OCR)
                </label>
                <input
                  type="date"
                  readOnly
                  value={dateOfBirth}
                  onChange={(e) => setDateOfBirth(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Số điện thoại</label>
                <input
                  type="text"
                  value={phone}
                  onChange={(e) => setPhone(e.target.value)}
                  placeholder="0901234567"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">Gmail *</label>
                <div className="mt-1 flex gap-2">
                  <input
                    type="email"
                    required
                    value={email}
                    onChange={(e) => {
                      setEmail(e.target.value);
                      setEmailOtpVerified(false);
                    }}
                    placeholder="example@gmail.com"
                    className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                  />
                  <button
                    type="button"
                    onClick={handleSendEmailOtp}
                    disabled={emailOtpSending || !email.trim()}
                    className="shrink-0 rounded-xl bg-slate-800 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-900 disabled:opacity-50"
                  >
                    {emailOtpSending ? "Đang gửi..." : "Gửi mã xác nhận"}
                  </button>
                </div>
                {(emailOtpSent || emailOtpVerified) && (
                  <div className="mt-2 flex gap-2">
                    <input
                      type="text"
                      value={emailOtpCode}
                      onChange={(e) => setEmailOtpCode(e.target.value)}
                      placeholder="Nhập mã xác nhận 6 số"
                      disabled={emailOtpVerified}
                      className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm disabled:bg-slate-100"
                    />
                    <button
                      type="button"
                      onClick={handleVerifyEmailOtp}
                      disabled={emailOtpVerifying || emailOtpVerified || !emailOtpCode.trim()}
                      className="shrink-0 rounded-xl bg-emerald-600 px-3 py-2 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                    >
                      {emailOtpVerified ? "Đã xác nhận" : emailOtpVerifying ? "Đang kiểm tra..." : "Xác nhận"}
                    </button>
                  </div>
                )}
                {emailOtpMsg && (
                  <p className={`mt-1 text-xs ${emailOtpVerified ? "text-emerald-700 font-medium" : "text-blue-700"}`}>
                    {emailOtpMsg}
                  </p>
                )}
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-600">
                  Nơi thường trú (OCR)
                </label>
                <input
                  type="text"
                  readOnly
                  value={address}
                  onChange={(e) => setAddress(e.target.value)}
                  placeholder="Địa chỉ trên CCCD"
                  className="mt-1 w-full rounded-xl border border-slate-300 bg-slate-100 px-3 py-2 text-sm text-slate-600 cursor-not-allowed"
                />
              </div>
            </div>

            {error && (
              <div className="rounded-xl bg-red-50 border border-red-200 px-3.5 py-2.5 text-sm text-red-700">
                {error}
              </div>
            )}

            <button
              type="submit"
              disabled={loading}
              className="w-full rounded-xl bg-blue-600 py-3 text-sm font-semibold text-white hover:bg-blue-700 disabled:opacity-50"
            >
              {loading ? "Đang tạo tài khoản..." : "Hoàn tất Đăng ký"}
            </button>
          </form>
        )}

        {/* REGISTER STEP 2: WEBCAM ACTIVE LIVENESS + FACE MATCH */}
        {mode === "register" && regStep === 2 && (
          <div className="mt-6 space-y-4">
            <div className="flex items-center justify-between">
              <div>
                <h2 className="text-base font-bold text-slate-900">
                  Bước 2/3: Quay khuôn mặt Cử động ngẫu nhiên & Đối chiếu CCCD
                </h2>
                <p className="text-xs text-slate-500">
                  Ảnh & video được mã hóa chuẩn AES-256-GCM trên máy chủ, chỉ Quản trị viên mới có quyền giải mã kiểm chứng.
                </p>
              </div>
              <button
                type="button"
                onClick={() => {
                  stopCamera();
                  setRegStep(1);
                }}
                className="text-xs font-semibold text-slate-600 hover:underline"
              >
                ← Quay lại
              </button>
            </div>

            <div className="rounded-2xl border border-slate-200 bg-slate-950 p-4 text-center text-white">
              {livenessPhase !== "DONE" ? (
                <>
                  <video
                    ref={videoRef}
                    muted
                    playsInline
                    className="mx-auto h-60 w-80 -scale-x-100 rounded-xl bg-slate-900 object-cover border border-slate-700"
                  />
                  <div className="mt-3 text-sm font-bold text-amber-300">
                    {liveStatusText || "Bấm nút bên dưới để bật Camera kiểm tra thực thể sống"}
                  </div>
                  {challenges.length > 0 && (
                    <div className="mt-2 flex justify-center gap-2 text-xs">
                      {challenges.map((c, idx) => (
                        <span
                          key={c}
                          className={`rounded-full px-2.5 py-0.5 font-semibold ${idx < challengeIdx
                            ? "bg-emerald-500/20 text-emerald-300"
                            : idx === challengeIdx
                              ? "bg-blue-500 text-white"
                              : "bg-slate-800 text-slate-400"
                            }`}
                        >
                          {idx < challengeIdx ? "✓ " : ""}
                          {c === "TURN_LEFT"
                            ? "Quay Trái"
                            : c === "TURN_RIGHT"
                              ? "Quay Phải"
                              : "Chớp mắt"}
                        </span>
                      ))}
                    </div>
                  )}
                  {livenessPhase === "IDLE" && (
                    <button
                      type="button"
                      onClick={startLivenessCamera}
                      className="mt-4 rounded-xl bg-blue-600 px-5 py-2.5 text-sm font-semibold text-white hover:bg-blue-700"
                    >
                      🎥 Bắt đầu Quay Xác thực Khuôn mặt
                    </button>
                  )}
                </>
              ) : (
                <div className="space-y-3 py-2">
                  <div className="flex items-center justify-center gap-6">
                    <div>
                      <img
                        src={cccdCroppedFace}
                        alt="CCCD"
                        className="mx-auto h-24 w-24 rounded-full border-2 border-blue-400 object-cover"
                      />
                      <div className="mt-1 text-xs text-slate-400">Ảnh trên CCCD</div>
                    </div>
                    <div className="text-xl font-bold">⇄</div>
                    <div>
                      {liveSelfieDataUrl && (
                        <img
                          src={liveSelfieDataUrl}
                          alt="Live Selfie"
                          className="mx-auto h-24 w-24 -scale-x-100 rounded-full border-2 border-emerald-400 object-cover"
                        />
                      )}
                      <div className="mt-1 text-xs text-slate-400">Khuôn mặt trực tiếp</div>
                    </div>
                  </div>

                  {faceMatchScore !== null && (
                    <div
                      className={`mx-auto inline-block rounded-xl px-4 py-2 text-sm font-bold ${faceMatchScore >= 60
                        ? "bg-emerald-500/20 text-emerald-300 border border-emerald-500/40"
                        : "bg-red-500/20 text-red-300 border border-red-500/40"
                        }`}
                    >
                      Độ tương đồng khuôn mặt: {faceMatchScore}%{" "}
                      {faceMatchScore >= 60 ? "(ĐẠT YÊU CẦU)" : "(KHÔNG KHỚP CCCD)"}
                    </div>
                  )}

                  <div>
                    <button
                      type="button"
                      onClick={startLivenessCamera}
                      className="text-xs text-blue-400 underline"
                    >
                      Quay lại lần nữa
                    </button>
                  </div>
                </div>
              )}
            </div>

            {error && (
              <div className="rounded-xl bg-red-50 border border-red-200 px-3.5 py-2.5 text-sm text-red-700">
                {error}
              </div>
            )}

            <button
              type="button"
              disabled={
                loading ||
                livenessPhase !== "DONE" ||
                faceMatchScore === null ||
                faceMatchScore < 60
              }
              onClick={handleCompleteRegistration}
              className="w-full rounded-xl bg-emerald-600 py-3 text-sm font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
            >
              {loading
                ? "Đang mã hóa AES-256-GCM & Tạo tài khoản..."
                : "Hoàn tất Đăng ký & Nhận Mã QR 2FA (1 lần)"}
            </button>
          </div>
        )}

        {/* REGISTER STEP 3: ONE-TIME TOTP QR + 8 BACKUP CODES (Issue 10) */}
        {regStep === 3 && (
          <div className="mt-6 space-y-4">
            <div className="rounded-2xl border border-amber-300 bg-amber-50 p-4 text-xs text-amber-950">
              <div className="font-bold text-sm">
                🔐 Bước 3/3: Thiết lập Bảo mật 2 lớp TOTP — Chỉ hiển thị ĐÚNG 1 LẦN DUY NHẤT!
              </div>
              <p className="mt-1">
                Vì lý do bảo mật, mã QR và khóa Secret dưới đây sẽ <strong>không bao giờ</strong> được
                API trả lại nữa sau khi bạn rời khỏi màn hình này.
              </p>
            </div>

            {!backupCodes && oneTimeTotp && (
              <form onSubmit={handleConfirmOneTimeTotp} className="space-y-4">
                <div className="flex flex-col items-center gap-3 rounded-2xl border border-slate-200 p-4">
                  {totpQrUrl && (
                    <img src={totpQrUrl} alt="One-Time TOTP QR" className="h-44 w-44 rounded-xl border p-2" />
                  )}
                  <div className="text-xs text-slate-600 text-center">
                    Quét bằng <strong>Google Authenticator</strong> hoặc nhập khóa thủ công:
                    <div className="mt-1 font-mono text-sm font-bold text-slate-900 bg-slate-100 px-3 py-1 rounded-lg">
                      {oneTimeTotp.secret}
                    </div>
                  </div>
                </div>

                <div>
                  <label className="block text-xs font-semibold text-slate-600">
                    Nhập mã 6 chữ số trên điện thoại để xác nhận kích hoạt *
                  </label>
                  <input
                    type="text"
                    maxLength={6}
                    required
                    value={totpConfirmCode}
                    onChange={(e) => setTotpConfirmCode(e.target.value.replace(/\D/g, ""))}
                    placeholder="000000"
                    className="mt-1 w-full rounded-xl border border-slate-300 px-4 py-2.5 text-center font-mono text-xl font-bold tracking-[0.3em]"
                  />
                </div>

                {idleNotice && (
                  <div className="rounded-xl bg-amber-50 border border-amber-200 px-3.5 py-2.5 text-sm text-amber-800">
                    Phiên làm việc đã tự động đăng xuất do không có thao tác trong 5 phút. Vui lòng đăng nhập lại.
                  </div>
                )}

                {error && (
                  <div className="rounded-xl bg-red-50 border border-red-200 px-3.5 py-2 text-sm text-red-700">
                    {error}
                  </div>
                )}

                <button
                  type="submit"
                  disabled={loading || totpConfirmCode.length !== 6}
                  className="w-full rounded-xl bg-blue-600 py-3 text-sm font-semibold text-white hover:bg-blue-700 disabled:opacity-50"
                >
                  {loading ? "Đang kích hoạt..." : "Xác nhận Mã 6 số & Nhận Mã Dự phòng"}
                </button>
              </form>
            )}

            {backupCodes && (
              <div className="space-y-4">
                <div className="rounded-2xl border border-emerald-300 bg-emerald-50 p-4">
                  <div className="text-sm font-bold text-emerald-900">
                    ✓ Đã kích hoạt 2FA TOTP! Hãy lưu lại 8 Mã Dự phòng (Backup Codes) dưới đây:
                  </div>
                  <p className="mt-1 text-xs text-emerald-800">
                    Mỗi mã dự phòng chỉ sử dụng được <strong>1 lần</strong> khi bạn mất điện thoại.
                  </p>
                  <div className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-4">
                    {backupCodes.map((code) => (
                      <div
                        key={code}
                        className="rounded-lg bg-white border border-emerald-200 py-1.5 text-center font-mono text-xs font-bold text-slate-900"
                      >
                        {code}
                      </div>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={downloadBackupCodesTxt}
                    className="mt-3 rounded-lg border border-emerald-600 bg-white px-3 py-1.5 text-xs font-semibold text-emerald-800 hover:bg-emerald-100"
                  >
                    ⬇ Tải tệp Mã dự phòng (.txt)
                  </button>
                </div>

                <button
                  type="button"
                  onClick={() => router.push("/dashboard")}
                  className="w-full rounded-xl bg-slate-900 py-3 text-sm font-semibold text-white hover:bg-slate-800"
                >
                  Tôi đã lưu Mã dự phòng — Vào Ngân hàng Số →
                </button>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

function readFileAsDataUrl(fileOrBlob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = (e) => reject(e);
    reader.readAsDataURL(fileOrBlob);
  });
}
