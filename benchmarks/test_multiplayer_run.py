import queue
import unittest

from multiplayer_run import target_health


class MultiplayerRunnerTest(unittest.TestCase):
    def test_health_uses_only_dedicated_scores_for_requested_targets(self):
        output = queue.Queue()
        output.put('[Server thread/INFO]: AnotherPlayer has 12 [awake_hp]')
        commands = []

        def command(value):
            commands.append(value)
            if value == 'scoreboard players get BenchOne awake_hp':
                output.put('[Server thread/INFO]: BenchOne has 10152 [awake_hp]')
            if value == 'scoreboard players get BenchTwo awake_hp':
                output.put('[Server thread/INFO]: BenchTwo has 10100 [awake_hp]')

        players = {'BenchOne': 'BenchOne', 'BenchTwo': 'BenchTwo'}
        self.assertEqual(target_health(command, output, [], players), {'BenchOne': 1015.2, 'BenchTwo': 1010.0})
        self.assertIn('scoreboard players reset BenchOne awake_hp', commands)
