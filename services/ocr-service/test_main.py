import base64
from unittest.mock import patch
from fastapi.testclient import TestClient
import main

client = TestClient(main.app)


def test_health_endpoint():
    res = client.get("/health")
    assert res.status_code == 200
    assert res.json() == {"status": "ok"}


def test_parse_cccd_lines_extracts_vietnamese_fields():
    lines = [
        "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM",
        "CĂN CƯỚC CÔNG DÂN",
        "Số / No.: 001200012345",
        "Họ và tên / Full name:",
        "NGUYỄN VĂN AN",
        "Ngày sinh / Date of birth: 15/08/2000",
        "Nơi thường trú / Place of residence: Cầu Giấy, Hà Nội",
    ]
    parsed = main.parse_cccd_lines(lines)
    assert parsed.nationalId == "001200012345"
    assert parsed.fullName == "NGUYỄN VĂN AN"
    assert parsed.dateOfBirth == "2000-08-15"
    assert "Hà Nội" in parsed.address


def test_ocr_cccd_endpoint_with_synthetic_png_and_mocked_engine():
    tiny_png_b64 = (
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk"
        "+A8AAQUBAScY42YAAAAASUVORK5CYII="
    )
    fake_ocr_boxes = [
        ([[0, 0], [10, 0], [10, 10], [0, 10]], "Số: 001200098765", 0.99),
        ([[0, 10], [10, 10], [10, 20], [0, 20]], "Họ và tên: TRAN THI BINH", 0.99),
        ([[0, 20], [10, 20], [10, 30], [0, 30]], "Ngày sinh: 02/09/1998", 0.99),
    ]
    with patch.object(main, "ocr_engine", return_value=(fake_ocr_boxes, None)), \
         patch.object(main, "vietocr_predictor", None):
        res = client.post(
            "/ocr/cccd",
            json={"imageBase64": f"data:image/png;base64,{tiny_png_b64}"},
        )

    assert res.status_code == 200
    body = res.json()
    assert body["nationalId"] == "001200098765"
    assert body["fullName"] == "TRAN THI BINH"
    assert body["dateOfBirth"] == "1998-09-02"


def test_ocr_cccd_rejects_corrupted_non_image_payload():
    corrupted_b64 = base64.b64encode(b"not-an-image-binary").decode("ascii")
    res = client.post("/ocr/cccd", json={"imageBase64": corrupted_b64})
    assert res.status_code in (400, 500)
