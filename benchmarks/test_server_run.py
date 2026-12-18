import unittest
import subprocess
from unittest.mock import Mock, patch

from server_run import mob_commands, stop_server


class ServerRunnerTest(unittest.TestCase):
    @patch('server_run.time.monotonic', return_value=538)
    def test_stop_caps_grace_and_only_kills_stuck_child(self, clock):
        child = Mock()
        child.poll.return_value = None
        stop_server(child, 540)
        child.stdin.write.assert_called_once_with('stop\n')
        child.wait.assert_called_once_with(timeout=2)
        child.kill.assert_not_called()
        child.wait.side_effect = [subprocess.TimeoutExpired('java', 2), 1]
        stop_server(child, 540)
        child.kill.assert_called_once()
        child.poll.return_value = 0
        stop_server(child, 540)
        self.assertEqual(2, child.stdin.write.call_count)

    def test_damage_readback_requires_every_target(self):
        from server_run import damaged_targets
        self.assertEqual(damaged_targets('Test passed, count: 1\nBENCHMARK complete\n[Server] Test passed, count: 80'), 80)
        self.assertIsNone(damaged_targets('Test passed, count: 1\nBENCHMARK complete\nTest failed'))

    def test_combat_coordinates_pair_a_zombie_with_a_cow(self):
        commands = list(mob_commands('combat', 13))
        self.assertEqual(len(commands), 26)
        self.assertIn('zombie -22 -60 14', commands[-2])
        self.assertIn('cow -22 -60 15', commands[-1])
        self.assertIn('awakebench_attacker', commands[-2])
        self.assertIn('awakebench_target', commands[-1])
