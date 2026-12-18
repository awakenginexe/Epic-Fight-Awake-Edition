from contextlib import redirect_stderr
import json
from io import StringIO
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from pathlib import Path
from zipfile import ZipFile

from client_run import (
    hardware_renderer, main, player_capture_error, round_order, sample_window_error, set_graphics_option, snapshot, stage,
    stage_musicbox, summarize_process, summarize_window_state, trial_timeout,
)


def write_mod(path, mod_id, dependency=None):
    metadata = f'[[mods]]\nmodId="{mod_id}"\n'
    if dependency:
        metadata += f'[[dependencies.{mod_id}]]\nmodId="{dependency}"\nmandatory=true\nside="BOTH"\n'
    with ZipFile(path, 'w') as jar:
        jar.writestr('META-INF/mods.toml', metadata)
    return path


class ClientRunnerTest(unittest.TestCase):
    def test_frame_profile_requires_jfr(self):
        with patch.object(sys, 'argv', ['client_run.py', '--frame-profile']), redirect_stderr(StringIO()) as err:
            with self.assertRaises(SystemExit):
                main()
        self.assertIn('--frame-profile requires --jfr', err.getvalue())

    def test_musicbox_stages_only_pinned_dependencies(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder)
            (cache / 'extra.exe').touch()
            (cache / 'ffmpeg').mkdir()
            binary = cache / 'ffmpeg/ffmpeg.exe'
            binary.touch()
            with patch('client_run.MUSICBOX', {'ffmpeg/ffmpeg.exe': 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'}):
                stage_musicbox(cache, cache / 'first')
                self.assertTrue((cache / 'first/musicbox/ffmpeg/ffmpeg.exe').is_file())
                self.assertFalse((cache / 'first/musicbox/extra.exe').exists())
                binary.write_bytes(b'changed')
                with self.assertRaises(ValueError):
                    stage_musicbox(cache, cache / 'second')

    def test_pre_events_and_reload_completion_are_not_body_draws(self):
        with tempfile.TemporaryDirectory() as temp:
            run = Path(temp)
            for name in ('screenshot.png', 'post-reload.png', 'inventory.png'):
                (run / name).touch()
            result = dict(visible_unique_players=80, minimum_player_draws=80, maximum_player_draws=80,
                          resource_reload_ms=15, inventory_screenshot=True, post_reload_frames=40)
            vanilla = lambda: player_capture_error(run, result, 80, False, True, True)
            self.assertIn('vanilla', vanilla())
            result.update(player_render_check='living_post', minimum_body_submissions=80, post_reload_bodies=79)
            self.assertIn('post-reload', vanilla())
            result['post_reload_bodies'] = 80
            self.assertIsNone(vanilla())
            result.pop('minimum_body_submissions')
            check = lambda: player_capture_error(run, result, 80, True, True, True)
            self.assertIn('body', check())
            result.update(minimum_body_submissions=80, post_reload_bodies=79)
            self.assertIn('post-reload', check())
            result['post_reload_bodies'] = 80
            self.assertIsNone(check())
            (run / 'post-reload.png').unlink()
            self.assertIn('post-reload', check())

    def test_default_command_accepts_one_client_and_rejects_live_batches(self):
        with patch('client_run.execute') as execute, patch.object(sys, 'argv', ['client_run.py']):
            main()
            args = execute.call_args.args[0]
            self.assertEqual((args.variants, args.scenario, args.repeats), (['A'], ['idle'], 1))
            self.assertEqual(args.timeout, 180)
            self.assertEqual(args.crowd_start, 12)
            self.assertFalse(args.choose_human)

        for opts in (['--repeats', '2'], ['--variants', 'A', 'B'], ['--scenario', 'idle', '--scenario', 'crowd']):
            with patch('client_run.execute') as execute, patch.object(sys, 'argv', ['client_run.py', *opts]):
                with redirect_stderr(StringIO()) as stderr, self.assertRaises(SystemExit):
                    main()
                execute.assert_not_called()
                self.assertIn('one client launch', stderr.getvalue())

        with patch('client_run.execute') as execute, patch.object(
            sys, 'argv', ['client_run.py', '--variants', 'A', 'B', '--suite-timeout', '240'],
        ):
            with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
                main()
            execute.assert_not_called()

    def test_render_validation_rejects_a_second_launch(self):
        args = ['client_run.py', '--scenario', 'render-validation', '--variants', 'B', 'D', '--suite-timeout', '240']
        with patch('client_run.execute') as execute, patch.object(sys, 'argv', args):
            with redirect_stderr(StringIO()) as stderr, self.assertRaises(SystemExit):
                main()
            self.assertIn('one client launch', stderr.getvalue())
            execute.assert_not_called()

    def test_stage_only_prepares_all_validation_variants_without_a_launcher(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            probe = write_mod(root / 'probe.jar', 'awake_benchmark')
            official = write_mod(root / 'official.jar', 'epicfight')
            optimizer = write_mod(root / 'optimizer.jar', 'epicfightoptimizer')
            previous = write_mod(root / '03.jar', 'epicfight_awake')
            current = write_mod(root / '04.jar', 'epicfight_awake')
            args = ['client_run.py', '--stage-only', '--scenario', 'render-validation', '--variants', 'B', 'D', 'G', 'H', 'I', 'J',
                    '--java', sys.executable, '--probe', str(probe), '--official', str(official), '--optimizer', str(optimizer),
                    '--next-candidate', str(previous), '--validation-candidate', str(current)]
            with patch.dict(sys.modules, minecraft_launcher_lib=None), patch('client_run.ROOT', root), \
                    patch('client_run.platform.platform', return_value='test'), \
                    patch('client_run.subprocess.Popen') as launch, patch.object(sys, 'argv', args):
                main()
            launch.assert_not_called()
            staged = next((root / '.local/benchmarks').glob('*/render-validation'))
            self.assertEqual({p.name for p in staged.iterdir()}, set('BDGHIJ'))
            for label, retained, lightweight in [('H', 'true', 'false'), ('I', 'false', 'true'), ('J', 'true', 'true')]:
                props = (staged / label / 'instance/config/epicfight_awake.properties').read_text(encoding='utf-8')
                self.assertIn('retainedIdleGeometry=' + retained, props)
                self.assertIn('distantMobRenderer=' + lightweight, props)
                self.assertIn('diagnostics=false', props)
                self.assertTrue((staged / label / 'instance/mods/04.jar').is_file())
                self.assertFalse((staged / label / 'result.json').exists())
            self.assertTrue((staged / 'G/instance/mods/03.jar').is_file())

    def test_compute_option_pins_awake_compute_skinning_for_awake_variants(self):
        for compute, expected in [(None, 'computeSkinning=off'), ('off', 'computeSkinning=off'), ('auto', 'computeSkinning=auto')]:
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                mods = {name: write_mod(root / (name + '.jar'), mod_id) for name, mod_id in
                        [('probe', 'awake_benchmark'), ('official', 'epicfight'), ('awake', 'epicfight_awake')]}
                args = ['client_run.py', '--stage-only', '--scenario', 'players', '--variants', 'F', '--java', sys.executable,
                        '--probe', str(mods['probe']), '--official', str(mods['official']), '--next-candidate', str(mods['awake'])]
                if compute:
                    args += ['--compute', compute]
                with patch.dict(sys.modules, minecraft_launcher_lib=None), patch('client_run.ROOT', root), \
                        patch('client_run.platform.platform', return_value='test'), \
                        patch('client_run.subprocess.Popen'), patch.object(sys, 'argv', args):
                    main()
                staged = next((root / '.local/benchmarks').glob('*/players/F'))
                props = (staged / 'instance/config/epicfight_awake.properties').read_text(encoding='utf-8')
                self.assertIn(expected, props)
                self.assertIn('indexedTranslucentGeometry=false', props)
                metadata = json.loads((staged / 'metadata.json').read_text(encoding='utf-8'))
                self.assertEqual(metadata['awake_options']['indexedTranslucentGeometry'], 'false')

    def test_gameplay_changes_only_staged_settings(self):
        with tempfile.TemporaryDirectory() as temp, patch('client_run.ROOT', Path(temp)):
            root = Path(temp)
            pack = root / 'pack'
            (pack / 'config').mkdir(parents=True)
            original = pack / 'config/oculus.properties'
            original.write_text('enableShaders=false')
            (pack / 'options.txt').write_text('resourcePacks:["vanilla"]')
            extra = root / 'armor.zip'
            with ZipFile(extra, 'w') as archive:
                archive.writestr('pack.mcmeta', '{}')
            args = ['client_run.py', '--stage-only', '--scenario', 'gameplay', '--variants', 'B',
                    '--java', sys.executable, '--pack', str(pack), '--choose-human', '--shader', 'on', '--armor-trims',
                    '--resource-pack', str(extra), '--probe', str(write_mod(root / 'probe.jar', 'awake_benchmark')),
                    '--official', str(write_mod(root / 'epic.jar', 'epicfight'))]
            with patch.object(sys, 'argv', args):
                main()
            instance = next((root / '.local/benchmarks').glob('*/gameplay/B/instance'))
            self.assertIn('armorTrims=true', (instance.parent / 'scenario.properties').read_text())
            self.assertTrue((instance / 'config/oculus.properties').read_text().strip().endswith('enableShaders=true'))
            self.assertIn('["vanilla", "file/armor.zip"]', (instance / 'options.txt').read_text())
            self.assertEqual(original.read_text(), 'enableShaders=false')
            self.assertFalse((pack / 'resourcepacks').exists())

    def test_origin_selection_requires_a_controlled_pack_players_run(self):
        for opts in (['--pack', 'pack', '--controlled'], ['--pack', 'pack', '--scenario', 'players'],
                     ['--controlled', '--scenario', 'players']):
            with patch('client_run.execute') as execute, patch.object(sys, 'argv', ['client_run.py', '--choose-human', *opts]):
                with redirect_stderr(StringIO()) as stderr, self.assertRaises(SystemExit):
                    main()
                execute.assert_not_called()
                self.assertIn('--choose-human requires', stderr.getvalue())

    def test_auto_cannot_inherit_forced_compute_and_pack_files_stay_local(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            pack = root / 'pack'
            (pack / 'mods').mkdir(parents=True)
            (pack / 'config').mkdir()
            config = pack / 'config/epicfight-client.toml'
            config.write_text('[ingame]\nuse_compute_shader = true\n')
            (pack / 'config/epicfight_awake.properties').write_text('forceCpu=true\ngpuSafety=false\ndiagnostics=true\n')
            (pack / 'kubejs/startup_scripts').mkdir(parents=True)
            (pack / 'kubejs/startup_scripts/init.js').write_text('// test')
            (pack / 'servers.dat').touch()
            mods = {name: write_mod(root / (name + '.jar'), mod_id) for name, mod_id in
                    [('probe', 'awake_benchmark'), ('official', 'epicfight'), ('awake', 'epicfight_awake')]}
            args = ['client_run.py', '--stage-only', '--scenario', 'players', '--variants', 'F', '--java', sys.executable,
                    '--probe', str(mods['probe']), '--official', str(mods['official']), '--next-candidate', str(mods['awake']),
                    '--compute', 'auto', '--pack', str(pack), '--awake-option', 'profile=Low-end',
                    '--controlled', '--choose-human']
            with patch('client_run.ROOT', root), patch.object(sys, 'argv', args):
                main()
            staged = next((root / '.local/benchmarks').glob('*/players/F'))
            self.assertIn('use_compute_shader = false', (staged / 'instance/config/epicfight-client.toml').read_text())
            self.assertIn('true', config.read_text())
            self.assertTrue((staged / 'instance/kubejs/startup_scripts/init.js').is_file())
            self.assertFalse((staged / 'instance/servers.dat').exists())
            metadata = json.loads((staged / 'metadata.json').read_text())
            self.assertEqual(metadata['awake_profile'], 'Low-end')
            self.assertTrue(metadata['choose_human'])
            self.assertIn('chooseHuman=true', (staged / 'scenario.properties').read_text().splitlines())
            self.assertEqual((metadata['width'], metadata['height'], metadata['heap_max']), (960, 540, '4G'))
            props = dict(line.split('=', 1) for line in (staged / 'instance/config/epicfight_awake.properties')
                         .read_text().splitlines() if '=' in line)
            self.assertEqual((props['forceCpu'], props['gpuSafety'], props['diagnostics']), ('false', 'true', 'false'))

    def test_closeup_flag_reaches_the_probe_config(self):
        for flag, expected in [([], 'closeup=false'), (['--closeup'], 'closeup=true')]:
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                mods = {name: write_mod(root / (name + '.jar'), mod_id) for name, mod_id in
                        [('probe', 'awake_benchmark'), ('official', 'epicfight')]}
                args = ['client_run.py', '--stage-only', '--scenario', 'players', '--variants', 'A', '--java', sys.executable,
                        '--probe', str(mods['probe']), '--official', str(mods['official']), *flag]
                with patch.dict(sys.modules, minecraft_launcher_lib=None), patch('client_run.ROOT', root), \
                        patch('client_run.platform.platform', return_value='test'), \
                        patch('client_run.subprocess.Popen'), patch.object(sys, 'argv', args):
                    main()
                staged = next((root / '.local/benchmarks').glob('*/players/A'))
                self.assertIn(expected, (staged / 'instance/config/scenario.properties').read_text(encoding='utf-8')
                              if (staged / 'instance/config/scenario.properties').exists() else (staged / 'scenario.properties').read_text(encoding='utf-8'))
                metadata = json.loads((staged / 'metadata.json').read_text(encoding='utf-8'))
                self.assertEqual(metadata['closeup'], bool(flag))

    def test_remaining_suite_time_caps_a_client_and_prevents_late_launch(self):
        with patch('client_run.time.monotonic', return_value=100):
            self.assertEqual(trial_timeout(180, None), 180)
            self.assertEqual(trial_timeout(180, 140), 40)
            self.assertEqual(trial_timeout(180, 500), 180)
            with self.assertRaises(TimeoutError):
                trial_timeout(180, 100)

    def test_timed_out_child_stops_and_keeps_partial_results(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            version = '1.20.1-forge-47.4.28'
            version_file = root / 'versions' / version / (version + '.json')
            version_file.parent.mkdir(parents=True)
            version_file.touch()
            probe = write_mod(root / 'probe.jar', 'awake_benchmark')
            official = write_mod(root / 'epicfight.jar', 'epicfight')
            launches = []

            def command(version, forge, options):
                launches.append(options['gameDirectory'])
                return [sys.executable, '-c', 'import time; time.sleep(30)']

            launcher = SimpleNamespace(command=SimpleNamespace(get_minecraft_command=command))
            args = ['client_run.py', '--variants', 'A', '--timeout', '1', '--suite-timeout', '15',
                    '--forge-root', str(root), '--java', sys.executable, '--probe', str(probe),
                    '--official', str(official)]
            with patch.dict(sys.modules, minecraft_launcher_lib=launcher), patch('client_run.ROOT', root), \
                    patch.object(sys, 'argv', args), redirect_stderr(StringIO()) as stderr, self.assertRaises(SystemExit):
                main()
            self.assertEqual(len(launches), 1)
            comparison = next((root / '.local/benchmarks').glob('*/comparison.json'))
            self.assertEqual(json.loads(comparison.read_text(encoding='utf-8'))[0]['variant'], 'A')
            self.assertIn('timeout', stderr.getvalue())

    def test_snapshot_survives_an_input_rebuild(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            probe = write_mod(root / 'probe.jar', 'awake_benchmark')
            original = probe.read_bytes()
            _, saved, _, _, _, _, _, _ = snapshot(root / 'inputs', None, probe, None, None, None)
            probe.write_bytes(b'rebuilt')
            self.assertEqual(saved.read_bytes(), original)

    def test_stages_c_with_official_dependency_and_rejects_incomparable_a(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            official = write_mod(root / 'epic-fight.jar', 'epicfight')
            awake = write_mod(root / 'awake.jar', 'epicfight_awake', 'epicfight')
            probe = write_mod(root / 'probe.jar', 'awake_benchmark')
            pack_mods = root / 'pack' / 'mods'
            pack_mods.mkdir(parents=True)
            write_mod(pack_mods / 'wrong-epic-fight.jar', 'epicfight')
            write_mod(pack_mods / 'optimizer.jar', 'epicfightoptimizer', 'epicfight')
            write_mod(pack_mods / 'weapons.jar', 'weapons', 'epicfight')
            staged = stage(root / 'C', pack_mods.parent, 'C', probe, official, awake, None)
            self.assertEqual(set(staged), {'epic-fight.jar', 'awake.jar', 'probe.jar', 'weapons.jar'})
            with self.assertRaisesRegex(ValueError, 'weapons.jar'):
                stage(root / 'A', pack_mods.parent, 'A', probe, official, awake, None)

    def test_candidate_and_alternating_order(self):
        self.assertEqual(round_order(['A', 'B', 'E'], 0), ['A', 'B', 'E'])
        self.assertEqual(round_order(['A', 'B', 'E'], 1), ['E', 'B', 'A'])
        self.assertEqual(round_order(['A', 'F', 'G'], 1, 2303), round_order(['A', 'F', 'G'], 1, 2303))
        self.assertEqual(set(round_order(['A', 'F', 'G'], 0, 2303)), {'A', 'F', 'G'})
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            probe = write_mod(root / 'probe.jar', 'awake_benchmark')
            official = write_mod(root / 'official.jar', 'epicfight')
            candidate = write_mod(root / 'candidate.jar', 'epicfight_awake', 'epicfight')
            staged = stage(root / 'E', None, 'E', probe, official, None, None, candidate)
            self.assertEqual(set(staged), {'probe.jar', 'official.jar', 'candidate.jar'})
            for variant, profile in [('F', 'High'), ('G', 'Maximum Performance')]:
                staged = stage(root / variant, None, variant, probe, official, None, None, next_candidate=candidate)
                self.assertEqual(set(staged), {'probe.jar', 'official.jar', 'candidate.jar'})
                self.assertIn('profile=' + profile, (root / variant / 'config/epicfight_awake.properties').read_text())

    def test_focus_history_counts_only_the_overlapping_sample_window(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'window-state.csv'
            path.write_text('epoch_ms,focused,iconified,screen_open,paused\n9,1,0,false,false\n12,0,0,false,false\n'
                            '16,0,1,true,true\n20,1,0,false,false\n', encoding='utf-8')
            self.assertEqual(summarize_window_state(path, {'sampleStartEpochMs': 10, 'sampleEndEpochMs': 19}),
                             {'focused_ms': 2, 'iconified_ms': 3, 'screen_open_ms': 3, 'paused_ms': 3, 'observed_ms': 9})

    def test_controlled_focus_rejects_unobserved_and_unfocused_samples(self):
        window = dict(iconified_ms=0, paused_ms=0, screen_open_ms=0, observed_ms=5000, focused_ms=5000)
        self.assertIsNone(sample_window_error(window, 5000, True))
        self.assertIsNotNone(sample_window_error({**window, 'focused_ms': 4999}, 5000, True))
        self.assertIsNotNone(sample_window_error({**window, 'observed_ms': 4999}, 5000, True))
        self.assertIsNotNone(sample_window_error(None, 5000, True))

    def test_compute_override_and_folded_software_renderer(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            set_graphics_option(root, 'use_compute_shader', True)
            set_graphics_option(root, 'use_compute_shader', False)
            set_graphics_option(root, 'enable_player_vanilla_model', False)
            text = (root / 'config/epicfight-client.toml').read_text(encoding='utf-8')
        self.assertEqual(text, '[ingame]\nenable_player_vanilla_model = false\nuse_compute_shader = false\n')
        self.assertTrue(hardware_renderer('NVIDIA GeForce RTX 4070'))
        self.assertFalse(hardware_renderer('Mesa llvmpipe'))
        self.assertFalse(hardware_renderer(None))

    def test_measures_only_the_probe_window(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'process.csv'
            path.write_text('epoch_ms,cpu_machine_pct,working_set_bytes\n9,90,900\n10,1.5,10\n\n19,2.5,20\n20,99,999\n',
                            encoding='utf-8')
            result = summarize_process(path, {'sampleStartEpochMs': 10, 'sampleEndEpochMs': 20})
            self.assertEqual(result['samples'], 2)
            self.assertEqual(result['cpu_machine_pct'], {'mean': 2.0, 'peak': 2.5})
            self.assertIsNone(result['gpu_busiest_engine_pct'])
