# App icon

The launcher icon is a photo of a whole russet potato, stood upright.

- Source: [Russet potato cultivar with sprouts.jpg](https://commons.wikimedia.org/wiki/File:Russet_potato_cultivar_with_sprouts.jpg)
  by ZooFari, Wikimedia Commons, released into the **public domain**.
- `make_icon.py <photo> <cutout.png>` cuts the right-hand (whole) potato out of its
  white background, removes the shadow and rotates it upright.
- `compose_icon.py <cutout.png> <out dir>` places it on the 108 dp adaptive-icon canvas
  (`fg_432.png`) and writes a round preview. The mipmaps in `app/src/main/res/` are
  that foreground resized; the background is `@color/ic_launcher_background`.

Needs Python 3 with Pillow.
