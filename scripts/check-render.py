"""Verify image upload, PDF rasterization and provider contracts without a live key."""

import base64
import os
import sys
import unittest
from io import BytesIO
from pathlib import Path
from unittest.mock import patch

import httpx
from fastapi import FastAPI, HTTPException
from fastapi.testclient import TestClient
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "services" / "api"))

import rendering


def sample(image_format: str) -> bytes:
    output = BytesIO()
    image = Image.new("RGB", (160, 120), (230, 212, 193))
    options = {"save_all": True, "append_images": [Image.new("RGB", (80, 180))]} if image_format == "PDF" else {}
    image.save(output, format=image_format, **options)
    return output.getvalue()


class RenderTests(unittest.TestCase):
    def setUp(self):
        app = FastAPI()
        app.include_router(rendering.router)

        def authenticate(request: rendering.Request):
            if not request.headers.get("authorization"):
                raise HTTPException(401, "sign_in_required")
            return {"id": 7}

        app.dependency_overrides[rendering.get_account] = authenticate
        self.client = TestClient(app)
        self.addCleanup(self.client.close)
        self.env = patch.dict(os.environ, {"AFTRO_OPENAI_API_KEY": "test-only-key", "AFTRO_RENDER_MODEL": ""})
        self.env.start()
        self.addCleanup(self.env.stop)
        limiter = patch.object(rendering, "rate_limit")
        self.limit = limiter.start()
        self.addCleanup(limiter.stop)

    def upload(self, source="photo", style="warm", view=None, raw=None, headers=None):
        params = {"source": source, "style": style}
        if view:
            params["view"] = view
        return self.client.post(
            "/api/v1/auth/render", params=params,
            content=sample("JPEG") if raw is None else raw,
            headers=headers if headers is not None else {
                "content-type": "application/octet-stream", "authorization": "Bearer sample",
            },
        )

    @patch.object(rendering.httpx, "post")
    def test_photo_keeps_camera_and_returns_jpeg(self, provider):
        jpeg = sample("JPEG")
        provider.return_value = httpx.Response(
            200, request=httpx.Request("POST", "https://api.openai.com/v1/images/edits"),
            json={"data": [{"b64_json": base64.b64encode(jpeg).decode()}]},
        )
        response = self.upload()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.content, jpeg)
        self.assertEqual(response.headers["content-type"], "image/jpeg")
        self.assertEqual(response.headers["cache-control"], "no-store")
        args, kwargs = provider.call_args
        self.assertEqual(args[0], "https://api.openai.com/v1/images/edits")
        self.assertIn("original camera position", kwargs["data"]["prompt"])
        self.assertEqual(kwargs["files"]["image"][2], "image/jpeg")
        self.limit.assert_called_once_with("interior-render", "7", 6)

    @patch.object(rendering, "render_image")
    def test_pdf_uses_only_first_page_and_selected_room(self, provider):
        provider.return_value = sample("JPEG")
        response = self.upload("plan", "minimal", "kitchen", sample("PDF"))
        self.assertEqual(response.status_code, 200)
        _, (name, picture, mime), prompt = provider.call_args.args
        self.assertEqual((name, mime), ("plan.png", "image/png"))
        with Image.open(BytesIO(picture)) as first_page:
            self.assertGreater(first_page.width, first_page.height)
            self.assertLessEqual(first_page.width, rendering.MAX_SIDE + 1)
        self.assertIn("inside the kitchen", prompt)
        self.assertIn("Scandinavian", prompt)

    @patch.object(rendering, "render_image")
    def test_disabled_and_invalid_requests_do_not_call_provider(self, provider):
        self.assertEqual(self.upload(headers={}).status_code, 401)
        self.assertEqual(self.upload("photo", view="whole").status_code, 422)
        self.assertEqual(self.upload("other").status_code, 422)
        self.assertEqual(self.upload(raw=b"broken").status_code, 422)
        self.assertEqual(self.upload(raw=b"%PDF-1.7", source="plan").status_code, 422)
        self.assertEqual(self.upload(raw=bytes(rendering.MAX_UPLOAD + 1)).status_code, 413)
        with patch.dict(os.environ, {"AFTRO_OPENAI_API_KEY": ""}):
            self.assertEqual(self.upload().json(), {"detail": "render_not_configured"})
        provider.assert_not_called()

    @patch.object(rendering.httpx, "post", side_effect=httpx.ReadTimeout("provider timeout"))
    def test_provider_timeout_is_reported(self, _provider):
        response = self.upload()
        self.assertEqual(response.status_code, 504)
        self.assertEqual(response.json(), {"detail": "render_timeout"})

    @patch.object(rendering, "render_image")
    def test_render_quota_prevents_provider_call(self, provider):
        self.limit.side_effect = HTTPException(429, "too_many_attempts")
        response = self.upload()
        self.assertEqual(response.status_code, 429)
        provider.assert_not_called()


if __name__ == "__main__":
    unittest.main()
