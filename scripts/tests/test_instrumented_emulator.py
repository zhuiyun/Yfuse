"""Keep the tablet check strict when API 37 reverts the launcher rotation."""
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from instrumented_emulator import ValidationSession, tablet_settings


class TabletSettingsTest(unittest.TestCase):
    def test_display_lock_survives_launcher_exit_and_each_resize(self):
        session = Mock(spec=ValidationSession)
        session.ui_package = ValidationSession.ui_package
        session.adb.side_effect = lambda *args, **kwargs: "Success" if args[0] == "install" else ""
        session.settings_layout.return_value = {}
        with tempfile.TemporaryDirectory() as output:
            session.output = Path(output)
            tablet_settings(session, Path("test.apk"))

        # Changing size or leaving the launcher can revert the lock to portrait.
        landscape = False
        measured = []
        for method, args, kwargs in session.method_calls:
            if method == "launch" or args[:3] == ("shell", "wm", "size"):
                landscape = False
            if args == ("shell", "wm", "user-rotation", "lock", "1"):
                landscape = True
            if method == "settings_layout":
                self.assertTrue(landscape, args[0])
                measured.append((kwargs["expected_width"], args[1]))
        self.assertEqual(measured, [(1800, True), (1050, True), (990, False), (1800, True)])
        session.restore.assert_called_once_with()
