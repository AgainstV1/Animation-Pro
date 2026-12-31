"""Tests for curated Blender 5.3.1 tools, dynamic bpy_* tools, and async MP4 render jobs."""

from __future__ import annotations

import base64
import json
import sys
import tempfile
import time
import unittest
from pathlib import Path

ADDON_ROOT = Path(__file__).resolve().parent.parent
if str(ADDON_ROOT) not in sys.path:
    sys.path.insert(0, str(ADDON_ROOT))

from animation_pro_mcp.config import McpConfig
from animation_pro_mcp.dispatcher import MainThreadDispatcher
from animation_pro_mcp.server import McpHttpServer
from tests.mock_bpy import MockBpyEnvironment


class ToolsBlender53Tests(unittest.TestCase):
    def setUp(self) -> None:
        self.env = MockBpyEnvironment()
        self.env.install()
        self.tmp = tempfile.TemporaryDirectory()
        self.cfg = McpConfig(
            host="127.0.0.1",
            port=0,
            bearer_token="tools-test-token",
            output_dir=self.tmp.name,
        )
        self.dispatcher = MainThreadDispatcher(direct_mode=True)
        self.server = McpHttpServer(self.cfg, dispatcher=self.dispatcher)

    def tearDown(self) -> None:
        self.tmp.cleanup()
        self.env.uninstall()

    def _call(self, name: str, arguments: dict | None = None) -> dict:
        return self.server._call_tool(name, arguments or {})

    def test_scene_modeling_modifier_material_light_camera_animation_rigging_flow(self) -> None:
        # 1. Primitive + Transform + Duplicate + Collection
        res = self._call("scene_create_primitive", {"type": "cube", "name": "Hero", "location": [0, 0, 1]})
        self.assertFalse(res["isError"])
        self.assertEqual(res["structuredContent"]["object_name"], "Hero")

        res = self._call("object_transform", {"name": "Hero", "rotation_deg": [0, 0, 45], "scale": [2, 2, 2]})
        self.assertFalse(res["isError"])
        self.assertAlmostEqual(res["structuredContent"]["rotation_deg"][2], 45.0, places=2)

        res = self._call("object_duplicate", {"name": "Hero", "new_name": "HeroCopy"})
        self.assertFalse(res["isError"])
        self.assertEqual(res["structuredContent"]["new_name"], "HeroCopy")

        res = self._call("collection_manage", {"action": "create", "collection": "Props"})
        self.assertFalse(res["isError"])
        res = self._call("collection_manage", {"action": "link", "collection": "Props", "object_name": "HeroCopy"})
        self.assertIn("HeroCopy", res["structuredContent"]["members"])

        # 2. Modeling + Modifiers
        res = self._call("mesh_edit_op", {"object_name": "Hero", "op": "bevel", "params": {"offset": 0.05}})
        self.assertFalse(res["isError"])

        res = self._call(
            "modifier_add",
            {"object_name": "Hero", "modifier_type": "SUBSURF", "modifier_name": "Sub", "properties": {"levels": 2}},
        )
        self.assertFalse(res["isError"])
        res = self._call("modifier_configure", {"object_name": "Hero", "modifier_name": "Sub", "properties": {"levels": 3}})
        self.assertFalse(res["isError"])
        res = self._call("modifier_apply", {"object_name": "Hero", "modifier_name": "Sub"})
        self.assertFalse(res["isError"])
        self.assertEqual(len(res["structuredContent"]["modifiers"]), 0)

        # 3. Material (NO use_nodes) + World (NO use_nodes)
        res = self._call(
            "material_create",
            {"name": "HeroMat", "object_name": "Hero", "base_color": [0.9, 0.2, 0.1, 1.0], "metallic": 0.8, "roughness": 0.2},
        )
        self.assertFalse(res["isError"])
        res = self._call("material_set_bsdf", {"name": "HeroMat", "emission_strength": 1.5})
        self.assertFalse(res["isError"])
        res = self._call("world_set_background", {"color": [0.02, 0.02, 0.04, 1.0], "strength": 0.5})
        self.assertFalse(res["isError"])

        # 4. Light + Camera
        res = self._call("light_create", {"type": "AREA", "name": "KeyLight", "energy": 250.0, "location": [4, -4, 5]})
        self.assertFalse(res["isError"])
        res = self._call("light_configure", {"name": "KeyLight", "energy": 400.0})
        self.assertEqual(res["structuredContent"]["energy"], 400.0)

        res = self._call("camera_create", {"name": "MainCam", "location": [6, -6, 4], "target_object": "Hero", "lens_mm": 50.0})
        self.assertFalse(res["isError"])
        self.assertTrue(res["structuredContent"]["active"])
        res = self._call("camera_aim_at", {"name": "MainCam", "target": [0, 0, 1]})
        self.assertFalse(res["isError"])

        # 5. Animation (Blender 5.3.1 channelbag API) + Timeline
        res = self._call("timeline_configure", {"frame_start": 1, "frame_end": 60, "fps": 30})
        self.assertFalse(res["isError"])
        res = self._call("keyframe_insert", {"object_name": "Hero", "data_path": "location", "frame": 1, "interpolation": "LINEAR"})
        self.assertFalse(res["isError"])
        self.assertEqual(res["structuredContent"]["channelbag_slot"], "OBSlot")
        res = self._call("keyframe_insert", {"object_name": "Hero", "data_path": "location", "frame": 30})
        self.assertFalse(res["isError"])
        res = self._call("keyframe_delete", {"object_name": "Hero", "data_path": "location", "frame": 30})
        self.assertFalse(res["isError"])

        # 6. Rigging
        res = self._call("armature_create", {"armature_name": "Rig"})
        self.assertFalse(res["isError"])
        res = self._call("armature_add_bone", {"armature_name": "Rig", "bone_name": "Root", "head": [0, 0, 0], "tail": [0, 0, 1]})
        self.assertFalse(res["isError"])
        res = self._call("armature_parent_with_weights", {"armature_name": "Rig", "mesh_name": "Hero"})
        self.assertFalse(res["isError"])
        res = self._call("pose_bone_transform", {"armature_name": "Rig", "bone_name": "Root", "rotation_deg": [0, 15, 0]})
        self.assertFalse(res["isError"])

        # 7. Introspection
        scene_info = self._call("scene_inspect")
        self.assertFalse(scene_info["isError"])
        self.assertEqual(scene_info["structuredContent"]["engine"], "BLENDER_EEVEE")
        obj_info = self._call("object_inspect", {"name": "Hero"})
        self.assertFalse(obj_info["isError"])
        mat_info = self._call("material_inspect", {"name": "HeroMat"})
        self.assertFalse(mat_info["isError"])

        # 8. Viewport Screenshot (real PNG bytes in MCP image block)
        shot = self._call("viewport_screenshot", {"max_width": 640, "max_height": 360})
        self.assertFalse(shot["isError"])
        img_blocks = [c for c in shot["content"] if c["type"] == "image"]
        self.assertEqual(len(img_blocks), 1)
        self.assertEqual(img_blocks[0]["mimeType"], "image/png")
        png_bytes = base64.b64decode(img_blocks[0]["data"])
        self.assertTrue(png_bytes.startswith(b"\x89PNG\r\n\x1a\n"))

        # 9. Project save/open & Asset export/import
        blend_path = Path(self.tmp.name) / "test.blend"
        res = self._call("project_save", {"path": str(blend_path)})
        self.assertFalse(res["isError"])
        self.assertTrue(blend_path.is_file())
        res = self._call("project_open", {"path": str(blend_path)})
        self.assertFalse(res["isError"])

        glb_path = Path(self.tmp.name) / "hero.glb"
        res = self._call("asset_export", {"format": "GLB", "path": str(glb_path)})
        self.assertFalse(res["isError"])
        res = self._call("asset_import", {"format": "GLB", "path": str(glb_path)})
        self.assertFalse(res["isError"])
        self.assertIn("ImportedGLTF", res["structuredContent"]["objects"])

        # Delete copy
        res = self._call("object_delete", {"name": "HeroCopy", "delete_data": True})
        self.assertFalse(res["isError"])

    def test_dynamic_bpy_tools_and_poll_failure(self) -> None:
        listed = self._call("bpy_list_operators", {"category": "mesh", "query": "bevel"})
        self.assertFalse(listed["isError"])
        ids = [o["id"] for o in listed["structuredContent"]["operators"]]
        self.assertIn("mesh.bevel", ids)

        desc = self._call("bpy_describe_operator", {"operator_id": "mesh.bevel"})
        self.assertFalse(desc["isError"])
        self.assertFalse(desc["structuredContent"]["poll_ok"])
        self.assertIn("offset", desc["structuredContent"]["properties"]["properties"])

        # poll() fails in OBJECT mode -> structured isError: true
        exec_fail = self._call("bpy_execute_operator", {"operator_id": "mesh.bevel", "params": {"offset": 0.1}})
        self.assertTrue(exec_fail["isError"])
        self.assertIn("poll()", exec_fail["content"][0]["text"])

        # Export catalog
        cat_path = Path(self.tmp.name) / "catalog.json"
        exported = self._call("bpy_export_catalog", {"output_path": str(cat_path)})
        self.assertFalse(exported["isError"])
        catalog = json.loads(cat_path.read_text(encoding="utf-8"))
        self.assertGreater(catalog["total_operators"], 10)

    def test_render_engines_reject_eevee_next_and_mp4_job_lifecycle(self) -> None:
        engines = self._call("render_list_engines")
        self.assertFalse(engines["isError"])
        self.assertIn("BLENDER_EEVEE", engines["structuredContent"]["engines"])
        self.assertNotIn("BLENDER_EEVEE_NEXT", engines["structuredContent"]["engines"])

        # Reject deprecated BLENDER_EEVEE_NEXT cleanly
        bad = self._call("render_animation_mp4", {"engine": "BLENDER_EEVEE_NEXT", "frame_start": 1, "frame_end": 3})
        self.assertTrue(bad["isError"])
        self.assertIn("BLENDER_EEVEE", bad["content"][0]["text"])

        # Submit valid async MP4 render job
        self.env.render_calls.clear()
        mp4_path = Path(self.tmp.name) / "out.mp4"
        sub = self._call(
            "render_animation_mp4",
            {"frame_start": 1, "frame_end": 5, "fps": 24, "width": 640, "height": 360, "engine": "BLENDER_EEVEE", "output_path": str(mp4_path)},
        )
        self.assertFalse(sub["isError"])
        job_id = sub["structuredContent"]["job_id"]
        self.assertEqual(sub["structuredContent"]["status"], "queued")
        self.assertEqual(sub["structuredContent"]["total_frames"], 5)

        # Wait for completion
        deadline = time.monotonic() + 5.0
        status_data = {}
        while time.monotonic() < deadline:
            st = self._call("render_job_status", {"job_id": job_id})
            self.assertFalse(st["isError"])
            status_data = st["structuredContent"]
            if status_data["state"] == "completed":
                break
            time.sleep(0.02)

        worker1 = self.server.render_jobs._threads.get(job_id)
        if worker1 is not None:
            worker1.join(timeout=2.0)

        self.assertEqual(status_data["state"], "completed")
        self.assertEqual(status_data["progress"], 1.0)
        self.assertEqual(status_data["current_frame"], 5)
        self.assertTrue(mp4_path.is_file())
        # Verify single genuine animation=True render call (never animation=False loop)
        self.assertEqual(len(self.env.render_calls), 1)
        rc = self.env.render_calls[0]
        self.assertTrue(rc["animation"])
        self.assertFalse(rc["write_still"])
        self.assertEqual(rc["frame_start"], 1)
        self.assertEqual(rc["frame_end"], 5)
        self.assertEqual(rc["media_type"], "VIDEO")
        self.assertEqual(rc["file_format"], "FFMPEG")
        self.assertEqual(rc["ffmpeg_format"], "MPEG4")
        self.assertEqual(rc["ffmpeg_codec"], "H264")
        # Verify Blender 5.3.1 MP4 settings ordering worked
        self.assertEqual(self.env.scene.render.image_settings.media_type, "VIDEO")
        self.assertEqual(self.env.scene.render.image_settings.file_format, "FFMPEG")
        self.assertEqual(self.env.scene.render.ffmpeg.format, "MPEG4")
        self.assertEqual(self.env.scene.render.ffmpeg.codec, "H264")
        # Verify handlers were cleanly removed
        self.assertEqual(len(self.env.app.handlers.render_write), 0)
        self.assertEqual(len(self.env.app.handlers.render_cancel), 0)

        # Cancel a running job deterministically without tearDown race
        import threading
        started_ev = threading.Event()
        release_ev = threading.Event()

        def _gate_handler(_scene) -> None:
            started_ev.set()
            release_ev.wait(timeout=2.0)

        self.env.app.handlers.render_write.append(_gate_handler)
        try:
            mp4_cancel_path = Path(self.tmp.name) / "cancelled.mp4"
            sub2 = self._call(
                "render_animation_mp4",
                {"frame_start": 1, "frame_end": 10, "output_path": str(mp4_cancel_path)},
            )
            jid2 = sub2["structuredContent"]["job_id"]
            self.assertTrue(started_ev.wait(timeout=2.0))
            cancelled = self._call("render_job_cancel", {"job_id": jid2})
            self.assertFalse(cancelled["isError"])
            self.assertEqual(cancelled["structuredContent"]["state"], "cancelled")
        finally:
            release_ev.set()
            worker2 = self.server.render_jobs._threads.get(jid2)
            if worker2 is not None:
                worker2.join(timeout=2.0)
            if _gate_handler in self.env.app.handlers.render_write:
                self.env.app.handlers.render_write.remove(_gate_handler)

        final_st = self._call("render_job_status", {"job_id": jid2})
        self.assertEqual(final_st["structuredContent"]["state"], "cancelled")
        self.assertEqual(len(self.env.app.handlers.render_write), 0)
        self.assertEqual(len(self.env.app.handlers.render_cancel), 0)


if __name__ == "__main__":
    unittest.main()
