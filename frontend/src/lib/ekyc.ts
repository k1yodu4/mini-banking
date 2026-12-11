export interface OcrExtractedCccd {
  nationalId: string;
  fullName: string;
  dateOfBirth: string; // YYYY-MM-DD
  address: string;
  rawText: string;
}

export type LivenessChallengeType = "TURN_LEFT" | "TURN_RIGHT" | "BLINK";

export interface FramePoseMetrics {
  detected: boolean;
  yawRatio: number; // ~0.50 center; >0.61 turned left (selfie view); <0.39 turned right (selfie view)
  ear: number; // Eye Aspect Ratio (~0.29 open, <0.22 closed/blink)
  descriptor: Float32Array | null;
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
let faceApiInstance: any = null;
let modelsLoaded = false;

export async function ensureFaceModelsLoaded() {
  if (modelsLoaded && faceApiInstance) return faceApiInstance;
  const faceapi = await import("@vladmandic/face-api");
  await Promise.all([
    faceapi.nets.tinyFaceDetector.loadFromUri("/models"),
    faceapi.nets.faceLandmark68Net.loadFromUri("/models"),
    faceapi.nets.faceRecognitionNet.loadFromUri("/models"),
  ]);
  faceApiInstance = faceapi;
  modelsLoaded = true;
  return faceapi;
}

export async function extractFaceDescriptorFromImage(
  imageSrc: string
): Promise<{ descriptor: Float32Array; croppedFaceDataUrl: string } | null> {
  const faceapi = await ensureFaceModelsLoaded();
  const img = await loadImageElement(imageSrc);

  const detection = await faceapi
    .detectSingleFace(img, new faceapi.TinyFaceDetectorOptions({ inputSize: 512, scoreThreshold: 0.25 }))
    .withFaceLandmarks()
    .withFaceDescriptor();

  if (!detection) return null;

  const box = detection.detection.box;
  const pad = Math.max(box.width, box.height) * 0.25;
  const sx = Math.max(0, box.x - pad);
  const sy = Math.max(0, box.y - pad);
  const sw = Math.min(img.width - sx, box.width + pad * 2);
  const sh = Math.min(img.height - sy, box.height + pad * 2);

  const canvas = document.createElement("canvas");
  canvas.width = 180;
  canvas.height = 180;
  const ctx = canvas.getContext("2d");
  if (ctx) {
    ctx.drawImage(img, sx, sy, sw, sh, 0, 0, 180, 180);
  }

  return {
    descriptor: detection.descriptor as Float32Array,
    croppedFaceDataUrl: canvas.toDataURL("image/jpeg", 0.88),
  };
}

export async function analyzeVideoFrame(
  videoEl: HTMLVideoElement,
  withDescriptor = false
): Promise<FramePoseMetrics> {
  const faceapi = await ensureFaceModelsLoaded();
  const opts = new faceapi.TinyFaceDetectorOptions({ inputSize: 320, scoreThreshold: 0.3 });

  if (withDescriptor) {
    const det = await faceapi
      .detectSingleFace(videoEl, opts)
      .withFaceLandmarks()
      .withFaceDescriptor();
    if (!det) return { detected: false, yawRatio: 0.5, ear: 0.3, descriptor: null };
    const { yawRatio, ear } = computeLandmarkPose(det.landmarks.positions);
    return { detected: true, yawRatio, ear, descriptor: det.descriptor as Float32Array };
  }

  const det = await faceapi.detectSingleFace(videoEl, opts).withFaceLandmarks();
  if (!det) return { detected: false, yawRatio: 0.5, ear: 0.3, descriptor: null };
  const { yawRatio, ear } = computeLandmarkPose(det.landmarks.positions);
  return { detected: true, yawRatio, ear, descriptor: null };
}

export function computeFaceMatchScore(cccdDesc: Float32Array, liveDesc: Float32Array): number {
  let sumSq = 0;
  for (let i = 0; i < cccdDesc.length; i++) {
    const diff = cccdDesc[i] - liveDesc[i];
    sumSq += diff * diff;
  }
  const distance = Math.sqrt(sumSq);
  // FaceNet 128-D Euclidean distance: <=0.55 same person (>=50.5%), >0.65 different person (<41.5%)
  const score = Math.max(0, Math.min(99.9, (1 - distance * 0.9) * 100));
  return Math.round(score * 10) / 10;
}

export function generateRandomLivenessChallenges(): LivenessChallengeType[] {
  const pool: LivenessChallengeType[] = ["TURN_LEFT", "TURN_RIGHT", "BLINK"];
  for (let i = pool.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [pool[i], pool[j]] = [pool[j], pool[i]];
  }
  return pool;
}

export async function runVietnameseCccdOcr(imageDataUrl: string): Promise<OcrExtractedCccd> {
  const Tesseract = await import("tesseract.js");
  const result = await Tesseract.recognize(imageDataUrl, "vie+eng");
  const text = result.data.text || "";
  return parseVietnameseCccdText(text);
}

function parseVietnameseCccdText(rawText: string): OcrExtractedCccd {
  const lines = rawText
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 1);

  // 1. Extract 12-digit CCCD (or 9-digit CMND)
  const idMatch = rawText.match(/\b(0\d{11}|\d{12}|\d{9})\b/);
  const nationalId = idMatch ? idMatch[1] : "";

  // 2. Extract Date of Birth (DD/MM/YYYY)
  let dateOfBirth = "";
  const dobMatch = rawText.match(/\b(0[1-9]|[12]\d|3[01])[\/\-](0[1-9]|1[0-2])[\/\-](19\d{2}|20[0-2]\d)\b/);
  if (dobMatch) {
    dateOfBirth = `${dobMatch[3]}-${dobMatch[2]}-${dobMatch[1]}`;
  }

  // 3. Extract Full Name (usually uppercase line right after "Họ và tên" / "Full name")
  let fullName = "";
  for (let i = 0; i < lines.length; i++) {
    const lower = lines[i].toLowerCase();
    if (lower.includes("họ và tên") || lower.includes("full name") || lower.includes("ho va ten")) {
      const colonParts = lines[i].split(":");
      if (colonParts.length > 1 && colonParts[1].trim().length >= 4) {
        fullName = cleanOcrName(colonParts[1]);
        break;
      }
      if (i + 1 < lines.length) {
        fullName = cleanOcrName(lines[i + 1]);
        break;
      }
    }
  }
  if (!fullName) {
    const upperCandidate = lines.find(
      (l) =>
        l.length >= 6 &&
        l === l.toUpperCase() &&
        !/CỘNG HÒA|ĐỘC LẬP|CĂN CƯỚC|SOCIALIST|CITIZEN|IDENTITY|VIỆT NAM/.test(l) &&
        !/\d/.test(l)
    );
    if (upperCandidate) fullName = cleanOcrName(upperCandidate);
  }

  // 4. Extract Address (after "Nơi thường trú" / "Place of residence")
  let address = "";
  for (let i = 0; i < lines.length; i++) {
    const lower = lines[i].toLowerCase();
    if (lower.includes("thường trú") || lower.includes("residence") || lower.includes("thuong tru")) {
      const afterColon = lines[i].split(":")[1]?.trim() || "";
      const nextLine = i + 1 < lines.length ? lines[i + 1] : "";
      address = [afterColon, nextLine].filter(Boolean).join(", ").trim();
      break;
    }
  }

  return { nationalId, fullName, dateOfBirth, address, rawText };
}

function cleanOcrName(s: string): string {
  return s.replace(/[^A-Za-zÀ-ỹĐđ\s]/g, " ").replace(/\s+/g, " ").trim();
}

function computeLandmarkPose(pts: { x: number; y: number }[]) {
  const leftJaw = pts[0];
  const rightJaw = pts[16];
  const noseTip = pts[30];
  const faceWidth = Math.max(1, rightJaw.x - leftJaw.x);
  const yawRatio = (noseTip.x - leftJaw.x) / faceWidth;

  const leftEar = eyeAspectRatio(pts.slice(36, 42));
  const rightEar = eyeAspectRatio(pts.slice(42, 48));
  const ear = (leftEar + rightEar) / 2;

  return { yawRatio, ear };
}

function eyeAspectRatio(eye: { x: number; y: number }[]) {
  const v1 = dist(eye[1], eye[5]);
  const v2 = dist(eye[2], eye[4]);
  const h = Math.max(1, dist(eye[0], eye[3]));
  return (v1 + v2) / (2.0 * h);
}

function dist(a: { x: number; y: number }, b: { x: number; y: number }) {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

function loadImageElement(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => resolve(img);
    img.onerror = (e) => reject(e);
    img.src = src;
  });
}
