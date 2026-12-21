import base64
import io
import re
from typing import Optional

import numpy as np
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from PIL import Image
from pydantic import BaseModel
from rapidocr_onnxruntime import RapidOCR

app = FastAPI(title="Mini-Banking CCCD OCR Service")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

ocr_engine = RapidOCR()

try:
    from vietocr.tool.config import Cfg
    from vietocr.tool.predictor import Predictor

    _v_config = Cfg.load_config_from_name("vgg_transformer")
    _v_config["device"] = "cpu"
    _v_config["predictor"]["beamsearch"] = False
    vietocr_predictor = Predictor(_v_config)
except Exception as e:
    print(f"[WARN] VietOCR not available, falling back to RapidOCR text: {e}")
    vietocr_predictor = None


class OcrRequest(BaseModel):
    imageBase64: str


class OcrResponse(BaseModel):
    nationalId: str = ""
    fullName: str = ""
    dateOfBirth: str = ""
    address: str = ""
    rawText: str = ""


def decode_base64_image(data_url: str) -> np.ndarray:
    if "," in data_url:
        data_url = data_url.split(",", 1)[1]
    img_bytes = base64.b64decode(data_url)
    img = Image.open(io.BytesIO(img_bytes)).convert("RGB")
    return np.array(img)


def parse_cccd_lines(lines: list[str]) -> OcrResponse:
    raw_text = "\n".join(lines)
    normalized_digits = raw_text.replace("O", "0").replace("o", "0")

    # 1. National ID (12 digits starting with 0, or 12/9 digits, tolerating spaces)
    no_line_match = re.search(r"(?:số|so|no\.?)[:\s/]*([0-9\s]{12,16})", normalized_digits, re.I)
    compact_no = re.sub(r"\s+", "", no_line_match.group(1)) if no_line_match else ""
    id_match = (
        re.search(r"(?<!\d)(0\d{11})(?!\d)", normalized_digits)
        or re.search(r"(?<!\d)(\d{12})(?!\d)", normalized_digits)
        or re.search(r"(?<!\d)0(\d{12})(?!\d)", normalized_digits)
        or re.search(r"(?<!\d)(\d{9})(?!\d)", normalized_digits)
    )
    national_id = compact_no if len(compact_no) in (9, 12) else (id_match.group(1) if id_match else "")

    # 2. Date of birth (DD/MM/YYYY)
    dob = ""
    dob_match = re.search(
        r"\b(0[1-9]|[12]\d|3[01])\s*[/\-.|]\s*(0[1-9]|1[0-2])\s*[/\-.|]\s*(19\d{2}|20[0-2]\d)\b",
        normalized_digits,
    )
    if dob_match:
        dob = f"{dob_match.group(3)}-{dob_match.group(2)}-{dob_match.group(1)}"

    # 3. Full name
    full_name = ""
    for i, line in enumerate(lines):
        lower = line.lower()
        if re.search(r"h[ọo]\s*(,?\s*ch[ữư]\s*đ[ệe]m\s*)?v[àa]\s*t[êe]n|ho\s*va\s*ten|full\s*name", lower):
            parts = line.split(":", 1)
            if len(parts) > 1 and len(parts[1].strip()) >= 4:
                full_name = parts[1].strip()
                break
            for j in range(i + 1, min(i + 3, len(lines))):
                cand = lines[j].strip()
                if len(cand) >= 4 and not re.search(r"ngày sinh|date of birth|giới tính|sex|quốc tịch", cand, re.I):
                    full_name = cand
                    break
            if full_name:
                break

    if not full_name:
        for line in lines:
            if (
                len(line) >= 6
                and line == line.upper()
                and not re.search(r"CỘNG HÒA|ĐỘC LẬP|CĂN CƯỚC|SOCIALIST|CITIZEN|IDENTITY|VIỆT NAM", line)
                and not re.search(r"\d", line)
            ):
                full_name = line.strip()
                break

    # 4. Address (Nơi thường trú)
    address = ""
    stop_addr_re = re.compile(
        r"c[óo]\s*gi[áa]|co\s*gia|date\s*of\b|\b\d{2}/\d{2}/\d{4}\b",
        re.I,
    )
    strip_noise_re = re.compile(r"\bdate\s*of\s*(?:expir\w*|\d+)?\b[:\s]*", re.I)
    label_addr_re = re.compile(
        r"^.*?(?:place\s*of\s*residence|n[ơo]i\s*th[ườuở]ng\s*tr[úu]|th[ườuở]ng\s*tr[úu]|thuong\s*tru|residence)\s*[:\-]*\s*",
        re.I,
    )
    for i, line in enumerate(lines):
        lower = line.lower()
        if re.search(r"th[ườuở]ng\s*tr[úu]|thuong\s*tru|place\s*of\s*residence|residence", lower):
            after_label = strip_noise_re.sub("", label_addr_re.sub("", line)).strip()
            addr_parts = [after_label] if after_label and not stop_addr_re.search(after_label) else []
            for j in range(i + 1, min(i + 4, len(lines))):
                cand = strip_noise_re.sub("", lines[j]).strip()
                if not cand or stop_addr_re.search(cand):
                    continue
                addr_parts.append(cand)
            address = ", ".join(addr_parts)
            break

    if not address:
        for i, line in enumerate(lines):
            if re.search(r"date\s*of\s*expir\w*", line, re.I) and i + 1 < len(lines):
                cand = strip_noise_re.sub("", lines[i + 1]).strip()
                if cand and not stop_addr_re.search(cand):
                    address = cand
                    break

    return OcrResponse(
        nationalId=national_id,
        fullName=full_name,
        dateOfBirth=dob,
        address=address,
        rawText=raw_text,
    )


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/ocr/cccd", response_model=OcrResponse)
def ocr_cccd(req: OcrRequest):
    try:
        img_np = decode_base64_image(req.imageBase64)
        img_pil = Image.fromarray(img_np)
        result, _ = ocr_engine(img_np)
        lines: list[str] = []
        for item in result or []:
            if not item or len(item) < 2:
                continue
            box, rapid_text = item[0], item[1].strip()
            if vietocr_predictor is not None and box:
                try:
                    xs = [p[0] for p in box]
                    ys = [p[1] for p in box]
                    pad = 2
                    crop = img_pil.crop((
                        max(0, int(min(xs)) - pad),
                        max(0, int(min(ys)) - pad),
                        min(img_pil.width, int(max(xs)) + pad),
                        min(img_pil.height, int(max(ys)) + pad),
                    ))
                    vn_text = vietocr_predictor.predict(crop).strip()
                    if vn_text:
                        lines.append(vn_text)
                        continue
                except Exception:
                    pass
            if rapid_text:
                lines.append(rapid_text)
        return parse_cccd_lines(lines)
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"OCR error: {e}")
