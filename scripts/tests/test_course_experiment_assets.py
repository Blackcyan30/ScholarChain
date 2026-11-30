"""check_assets accepts only the per-asset, machine-unique branch names (P14-T11)."""

from copy import deepcopy
import json
import unittest

from scripts.lib import course_experiment as adapter
from scripts.tests import test_bounded_workflow_render as render_test
from scripts.tests.test_course_experiment import definition

STEMS = ("HeadAsset", "VerifyAsset", "VerifiedAsset", "InvalidAsset")


def unsuffixed(branch):
    """The pre-P14-T11 branch shape, which Step Functions refuses with DUPLICATE_STATE_NAME."""
    index = branch["StartAt"].removeprefix("HeadAsset")
    text = json.dumps(branch)
    for stem in STEMS:
        text = text.replace(f'"{stem}{index}"', f'"{stem}"')
    return json.loads(text)


class CheckAssetsTest(unittest.TestCase):
    def assert_refused(self, states, hadoop):
        with self.assertRaisesRegex(adapter.ops.OperationError,
                                    "approved workflow lacks bounded artifact checksum enforcement"):
            adapter.check_assets(states, hadoop)

    def test_indexed_unique_branch_names_are_accepted(self):
        for hadoop in (True, False):
            with self.subTest(hadoop=hadoop):
                states = definition(hadoop=hadoop)["States"]
                branches = states["CheckReleaseArtifacts"]["Branches"]
                names = [name for branch in branches for name in branch["States"]]
                self.assertEqual(len(names), len(set(names)))
                adapter.check_assets(states, hadoop)

    def test_wrong_branch_shapes_are_refused_with_the_enforcement_error(self):
        def mutate(change):
            states = definition(hadoop=True)["States"]
            change(states["CheckReleaseArtifacts"]["Branches"])
            return states

        def rename(branch, old, new):
            branch["States"][new] = branch["States"].pop(old)

        def reroute(branch, field, target):
            branch["States"]["VerifyAsset1"][field] = target

        cases = {
            # The old fixed names in every branch: the duplicate shape the S2 plan refused.
            "unsuffixed names": lambda b: b.__setitem__(slice(None), [unsuffixed(x) for x in b]),
            "one branch unsuffixed": lambda b: b.__setitem__(1, unsuffixed(b[1])),
            # Branches in a different order would carry another branch's index.
            "swapped branches": lambda b: b.reverse(),
            "duplicate branch": lambda b: b.__setitem__(2, deepcopy(b[0])),
            "wrong start": lambda b: b[1].__setitem__("StartAt", "VerifyAsset1"),
            "head skips verify": lambda b: b[1]["States"]["HeadAsset1"].__setitem__(
                "Next", "VerifiedAsset1"),
            "verify defaults to success": lambda b: reroute(b[1], "Default", "VerifiedAsset1"),
            "missing invalid state": lambda b: b[1]["States"].pop("InvalidAsset1"),
            "renamed verified state": lambda b: rename(b[1], "VerifiedAsset1", "VerifiedAssetX"),
            "invalid state succeeds": lambda b: b[1]["States"]["InvalidAsset1"].__setitem__(
                "Type", "Succeed"),
            "no checksum mode": lambda b: b[1]["States"]["HeadAsset1"]["Arguments"].pop("ChecksumMode"),
            "no branch states": lambda b: b[1].pop("States"),
        }
        for name, change in cases.items():
            with self.subTest(name):
                self.assert_refused(mutate(change), hadoop=True)

    @unittest.skipUnless(render_test.TERRAFORM, "set SC_TERRAFORM to the pinned Terraform executable")
    def test_the_rendered_workflow_of_every_running_sitting_passes(self):
        fixture = render_test.BoundedWorkflowRenderTest()
        for sitting, (settings, options) in fixture.sitting_modes().items():
            if settings is None or options.get("cleanup") or "mode" not in settings:
                continue
            with self.subTest(sitting=sitting):
                states = fixture.render(settings, **options)
                adapter.check_assets(states, settings["mode"] == "hadoop-j09")


if __name__ == "__main__":
    unittest.main()
