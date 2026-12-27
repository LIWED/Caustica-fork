"""Scalar optical reference for two finite, air-separated parallel glass panes."""
from dataclasses import dataclass
from math import hypot, sqrt


@dataclass(frozen=True)
class Pane:
    entry: float
    exit: float
    ior: float
    minimum: tuple
    maximum: tuple


def transmit(eye, panes, *, endpoint=None, sky=None):
    """Return the incident unit direction and four ordered interface points.

    Coordinates use the common pane normal as +z. A finite endpoint is a
    world position. A sky endpoint is an outgoing direction in air.
    """
    first, second = panes
    if (endpoint is None) == (sky is None):
        raise ValueError("Supply one finite endpoint or one sky direction")
    if not eye[2] < first.entry < first.exit < second.entry < second.exit:
        return None
    if min(first.ior, second.ior) < 1.0:
        return None
    if endpoint is not None and endpoint[2] <= second.exit:
        return None
    if sky is not None and sky[2] <= 0.0:
        return None

    if endpoint is not None:
        dx, dy = endpoint[0] - eye[0], endpoint[1] - eye[1]
    else:
        dx, dy = sky[:2]
    lateral = hypot(dx, dy)
    axis = (dx / lateral, dy / lateral) if lateral else (0.0, 0.0)
    inside = [(pane.exit - pane.entry, pane.ior) for pane in panes]

    def advance(dz, ior, tangent):
        return dz * tangent / sqrt(ior * ior - tangent * tangent)

    if endpoint is not None:
        air = endpoint[2] - eye[2] - sum(dz for dz, _ in inside)
        lo, hi = 0.0, 1.0
        for _ in range(54):
            trial = (lo + hi) * 0.5
            if trial == 1.0:
                break
            shift = advance(air, 1.0, trial)
            shift += sum(advance(dz, ior, trial) for dz, ior in inside)
            if shift < lateral:
                lo = trial
            else:
                hi = trial
        tangent = (lo + hi) * 0.5 if lateral else 0.0
    else:
        tangent = lateral / hypot(lateral, sky[2])
    if tangent >= 1.0:
        return None
    offsets = [(first.entry, 1.0), (first.exit, first.ior),
               (second.entry, 1.0), (second.exit, second.ior)]
    points = []
    z, shift = eye[2], 0.0
    for i, (destination, ior) in enumerate(offsets):
        shift += advance(destination - z, ior, tangent)
        point = (eye[0] + shift * axis[0], eye[1] + shift * axis[1], destination)
        bounds = panes[i // 2]
        if not all(a < x < b for x, a, b in zip(point, bounds.minimum, bounds.maximum)):
            return None
        points.append(point)
        z = destination
    return (axis[0] * tangent, axis[1] * tangent, sqrt(1.0 - tangent * tangent)), tuple(points)


if __name__ == "__main__":
    import unittest
    from dataclasses import replace
    from math import sin, tan, asin

    class TransmissionTest(unittest.TestCase):
        panes = (Pane(2.0, 2.2, 1.50, (-5, -5), (5, 5)),
                 Pane(2.7, 3.5, 1.62, (-5, -5), (5, 5)))
        eye = (0.0, 0.0, 0.0)

        def test_vertical(self):
            ray, hits = transmit(self.eye, self.panes, endpoint=(0, 0, 7))
            self.assertEqual(ray, (0.0, 0.0, 1.0))
            self.assertEqual(hits, ((0, 0, 2), (0, 0, 2.2), (0, 0, 2.7), (0, 0, 3.5)))

        def test_finite_round_trip_against_forward_snell(self):
            for angle in (0.05, 0.3, 0.7):
                for depth in (3.8, 7.0, 30.0):
                    x = (depth - 1.0) * tan(angle)
                    x += 0.2 * tan(asin(sin(angle) / 1.50))
                    x += 0.8 * tan(asin(sin(angle) / 1.62))
                    ray, _ = transmit(self.eye, self.panes, endpoint=(0.6*x, -0.8*x, depth))
                    self.assertAlmostEqual(ray[0], 0.6*sin(angle), places=13)
                    self.assertAlmostEqual(ray[1], -0.8*sin(angle), places=13)

        def test_sky_is_translation_invariant(self):
            direction = (0.4, -0.2, 1.0)
            ray, hits = transmit(self.eye, self.panes, sky=direction)
            moved, moved_hits = transmit((0.2, 0, 0), self.panes, sky=direction)
            self.assertEqual(ray, moved)
            self.assertAlmostEqual(hits[1][0] + 0.2, moved_hits[1][0])

        def test_reject_exit_beyond_finite_face(self):
            ray, hits = transmit(self.eye, self.panes, endpoint=(3, 0, 6))
            self.assertGreater(ray[0], 0.0)
            cut = (hits[2][0] + hits[3][0]) * 0.5
            clipped = self.panes[0], replace(self.panes[1], maximum=(cut, 5))
            self.assertIsNone(transmit(self.eye, clipped, endpoint=(3, 0, 6)))

        def test_reject_other_topologies(self):
            touching = self.panes[0], replace(self.panes[1], entry=self.panes[0].exit)
            self.assertIsNone(transmit(self.eye, touching, endpoint=(0, 0, 7)))
            self.assertIsNone(transmit(self.eye, self.panes, endpoint=(0, 0, 3)))
            self.assertIsNone(transmit(self.eye, self.panes, sky=(0, 0, -1)))

    unittest.main()
