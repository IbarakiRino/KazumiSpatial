# Theater models

**Home Theater** and **Grand Cinema** are © 2026 Sean Gilleece / Woodford XR.
They were created for Woodford XR’s Depthray player and distributed by Dreama
under the [Creative Commons Attribution 4.0 International license](https://creativecommons.org/licenses/by/4.0/).

- [Dreama's Home Theater attribution](https://github.com/yexrob/dreama/blob/eb1b6c51136e782cd6517d542d6224b9aba4cfcd/player/tools/rooms/home-theater/NOTE.txt)
- [Dreama's Grand Cinema attribution](https://github.com/yexrob/dreama/blob/eb1b6c51136e782cd6517d542d6224b9aba4cfcd/player/tools/rooms/grand-cinema/NOTE.txt)
- [Pinned geometry and 2048px baked textures](https://github.com/yexrob/dreama/tree/eb1b6c51136e782cd6517d542d6224b9aba4cfcd/player/app/src/main/assets/rooms)

KazumiSpatial converted Dreama’s single-part `.room` geometry and decoded the
2048×2048 ASTC atlases into lossless PNG textures. It packages the two results
as GLB scenes with unlit materials, and scales and positions them at runtime to
fit its adjustable screen. The 3D mesh and UV coordinates come from the credited models.

# Photographic environments

- [Music Hall 01](https://polyhaven.com/a/music_hall_01) by Sergej Majboroda, Poly Haven. Shown as Music Hall in KazumiSpatial.
- [Voortrekker Interior](https://polyhaven.com/a/voortrekker_interior) by Dimitrios Savva (photography) and Jarod Guest (processing), Poly Haven. Shown as Marble Hall in KazumiSpatial.

Both sources are distributed under [CC0 1.0 Universal](https://polyhaven.com/license).
KazumiSpatial resized the published tone-mapped panoramas from 8192 × 4096 to
4096 × 2048, aligned them to the center aisle or a marble arch, and lowered the
brightness and saturation for viewing video. The GLBs embed the photos inside
unlit spheres. Each panorama is photographed from a fixed point and supports
looking around the scene from that point.

# Architectural auditorium

This scene uses the seating and stepped floor meshes from [Cinema auditorium,
150 seats, stadium seating](https://www.innerscene.com/tools/library/3d-parts/cinema-auditorium-150-seats-stadium-seating-1e675bdc),
an Innerscene Corp original dedicated under [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
KazumiSpatial adapted the seat rows and viewing position and added the enclosing
walls, walnut and bronze details, aisle lighting, acoustic panels, ceiling, and
framed projection surface. The 7.20 × 4.05 m matte backing sits at 10.20 m;
KazumiSpatial renders video at 10.17 m to keep it just in front of that surface.
The room uses unlit textured geometry and baked vertex shading.
