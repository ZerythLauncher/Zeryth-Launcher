#!/usr/bin/env python3
"""Zeryth H14: bundle the exact MCPE touch textures Starling uses.

Source: Mojang/bedrock-samples at revision 46ba6ea985fb5a92d79a9419198f10dda14c199d
(resource_pack/textures/gui/**), the same overlay pack and files as
Starling v0.9.3 packaging/android/bedrock-controls.json (60 files,
%.1f KB of PNGs + the pack LICENSE.md). Downloaded from raw.githubusercontent.com,
verified by sha256 + size, and written into the prepared Horizon resources
tree at assets/minecraft/textures/gui/bedrock/<path>, where the HUD atlas
walks textures and exposes them as sprites gui/bedrock/<path>. Idempotent:
existing files with the right size and sha256 are kept.

Starling's own drawn utility buttons (pause, inventory, settings; Starling's
packaging/android + crates/sunrise-client assets/touch, MIT) are bundled too:
bedrock_touch.rs stamps Starling's glyphs (pause bars, inventory dots) on the
blanked bedrock plate, uses the custom_blank plate for the gear glyph, and
android_utility_sprites writes the final sprites into android-controls. Those
six 22x22 PNGs are embedded below (base64 + sha256) under zeryth/, so Horizon
draws the exact sprites Starling shows instead of the raw bedrock pause/gear
icons and white dots.
"""
import hashlib, pathlib, sys, time, urllib.request

REVISION = "46ba6ea985fb5a92d79a9419198f10dda14c199d"
BASE = f"https://raw.githubusercontent.com/Mojang/bedrock-samples/{REVISION}/"
ATTEMPTS = 8


def fetch(url: str) -> bytes:
    """GET with retries: raw.githubusercontent.com answers 503 (Backend.max_conn)
    under bursty CI egress; back off and retry every failure."""
    last = None
    for attempt in range(ATTEMPTS):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "zeryth-horizon-ci"})
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except Exception as error:  # noqa: BLE001 - retried below, then reported
            last = error
            time.sleep(min(2.0 * (attempt + 1), 12.0))
    raise RuntimeError(f"{url}: {last}")

FILES = [
    ("controls/dismount.png", "gui/controls/dismount.png", "c39e1717abf0db66ab6d371968a2fc8b3cf05ea98edc5565005c473921f6ad13", 219),
    ("controls/dismount_pressed.png", "gui/controls/dismount_pressed.png", "9333c01ae69d45c088d14be0b304da2572691ec57c684b86e6aea7be45613fff", 224),
    ("controls/down.png", "gui/controls/down.png", "8bd75eb0cd3c2f4b1190186c9c3af33eb308b5a4403b9b5773410caeb544cda7", 289),
    ("controls/down_left.png", "gui/controls/down_left.png", "4fe8378aaf72f3164a932d4c324bf1e86038ab33712b8c7f10f09f88166207cb", 198),
    ("controls/down_left_pressed.png", "gui/controls/down_left_pressed.png", "35fd2f90e1b76f6471714243c763ce1fb2d945feac89578e4a6184940c11d2e1", 198),
    ("controls/down_pressed.png", "gui/controls/down_pressed.png", "5063b4957b363a19b257dd702b8866a075e1b369c7d011c0467b01c07e2b2751", 252),
    ("controls/down_right.png", "gui/controls/down_right.png", "748d2b1753e2d7f75d40f7e3efaa25c5eb776fc734838850767b6ba681e1ec73", 200),
    ("controls/down_right_pressed.png", "gui/controls/down_right_pressed.png", "95f8d94972916372e5eca1d1e9063227f67d1b2d23d713f491d6f2eaa61b4e37", 196),
    ("controls/flyingascend.png", "gui/controls/flyingascend.png", "546b8b85af6888c6183112bfc03572e30649e8529d001106dd706dbaf44cc943", 696),
    ("controls/flyingascend_pressed.png", "gui/controls/flyingascend_pressed.png", "ddc6a307855dc1db3624d3faf371410c9fb68e5a37656a9130d2e09c1c14e51f", 696),
    ("controls/flyingdescend.png", "gui/controls/flyingdescend.png", "10463eb341019b5c02d962b37e5e261b821a20566ba54e2553436c059e139d56", 696),
    ("controls/flyingdescend_pressed.png", "gui/controls/flyingdescend_pressed.png", "7cb0dda7c09cbef72fcb0e2d6b8ee78de60660f3aa5fe4b1dabbdde96c15e730", 696),
    ("controls/jump.png", "gui/controls/jump.png", "fe455f0193dd2061cace38f46815e417108a0155a39b107f5b68eccac9e0db9b", 696),
    ("controls/jump_dpad.png", "gui/controls/jump_dpad.png", "150dc0f8e06dfb40d22b4e555240ad1c69c9b9d40b31dd578536b9cf490b5ec7", 232),
    ("controls/jump_dpad_pressed.png", "gui/controls/jump_dpad_pressed.png", "879023333892b807f95362d0d341abca91dbf8a158804b293582698281ab4cff", 235),
    ("controls/jump_pressed.png", "gui/controls/jump_pressed.png", "bfae2246af37c35f89f41b73b7c33b44d8c9409882dbf5d44d7c5a51cb6d7c8c", 696),
    ("controls/large_button.png", "gui/controls/large_button.png", "cb21e7b304fd7ff341198b698529146d25032637e784256434c3551466a1fcf5", 274),
    ("controls/large_button_pressed.png", "gui/controls/large_button_pressed.png", "06b11995543ff5d76c6283cbcc64f0d6a4d77a87b5c3b7ffc1b2c9bde7aae5be", 290),
    ("controls/left.png", "gui/controls/left.png", "9e237804563765a8845d416fa0ad420bd8c3a3d634fb60d9fbf0933f2b4146f1", 287),
    ("controls/left_pressed.png", "gui/controls/left_pressed.png", "4acaf31a1b3c66cf8c7432544b26d3b064aca3e4a7a94374c1ab4ed04cc8fa65", 259),
    ("controls/right.png", "gui/controls/right.png", "44e25a90580a8dff49431c009a1940ecb3bed6ee82eafff16323e98ed7fdee28", 291),
    ("controls/right_pressed.png", "gui/controls/right_pressed.png", "a5f30f5e78fd2bcfb0a6cfadcb0110f50fa7a83f3a05cdc09d5650bbb3a2408f", 255),
    ("controls/sneak.png", "gui/controls/sneak.png", "df329b7904dfbaf95d6f541db5d635d09504d544c7f8bad7ea2cbe7aa85f30fe", 291),
    ("controls/sneak_dpad.png", "gui/controls/sneak_dpad.png", "36fed0c175518af5b7a8b729d4de31be2a51c598255eb5e1d382bc9c0d20f1b1", 242),
    ("controls/sneak_dpad_pressed.png", "gui/controls/sneak_dpad_pressed.png", "84c6d43bd275ff504053b73c601af7dba9ce45eecedb877aaf0861da8c371757", 245),
    ("controls/sneak_pressed.png", "gui/controls/sneak_pressed.png", "883b1820840a7188c8c5f2bf8c8d8cf9fe4fe0ee926c5fbac3dc693766538882", 696),
    ("controls/up.png", "gui/controls/up.png", "42d95a9c0e7a134a4a018290d3838c4aef118fb701a3e3be8e8e517526ae7280", 284),
    ("controls/up_left.png", "gui/controls/up_left.png", "d5913dc0f53ccccdbd5c59a046740ce37ba2a84f11eb10d46d6be84bc28a0ce1", 197),
    ("controls/up_left_pressed.png", "gui/controls/up_left_pressed.png", "5a9a744eaddeff9dc20e638a031ac0e150707f12f730712357f6c9139cdddfce", 196),
    ("controls/up_pressed.png", "gui/controls/up_pressed.png", "c1475c544cf9d2584358924048f46bc783d13e3236925de6e9d3e8b6feaf172a", 314),
    ("controls/up_right.png", "gui/controls/up_right.png", "4f99a00e6c88d57498107f463cd35b2d487bc60aeb044bde77a341609ee5274c", 200),
    ("controls/up_right_pressed.png", "gui/controls/up_right_pressed.png", "c0cd8157cf6d73bae365cf09b3a11240ebb3193b0ce1ace1457d66e7da30de4a", 200),
    ("controls/waterascend.png", "gui/controls/waterascend.png", "f8dad9878094c9623983474de9b739bd98f3542c8870e975b5df0dfefc3188e0", 696),
    ("controls/waterascend_pressed.png", "gui/controls/waterascend_pressed.png", "23181424ab6934b78421410793b9d85abf5943fcb45bffdb5e44414a2a6dd79c", 696),
    ("controls/waterdescend.png", "gui/controls/waterdescend.png", "6b3d07a966464d3c86f89dc656c2e7bb5d1f6e9f485b3e668d815a4589f284e6", 696),
    ("controls/waterdescend_pressed.png", "gui/controls/waterdescend_pressed.png", "770cfa63189fe54f404e54710df4002706d9ed4752de594526ad2cb8136bf886", 696),
    ("gui.png", "gui/gui.png", "4ca9d1f0a4bd02301cd7ced69c3ea8a62a622016a8b8b018283339983c0eb7dd", 30919),
    ("touchgui.png", "gui/touchgui.png", "c80ae0390d06577a775f0c33a27fd315b8b0a819f5b58f918d4295e26e4f6994", 13201),
    ("touchgui2.png", "gui/touchgui2.png", "cdb0d3bec84befc0b8311a90e0f4e7ca3b79988ee9ef59e309b1d6bb29bc8ace", 3050),
    ("ui/attack.png", "ui/attack.png", "72e422880e85f0b57818b7024a8602d9ef875c40b9d437a22c34c313b09e02fb", 696),
    ("ui/attack_pressed.png", "ui/attack_pressed.png", "6f72c27298ab5473f6ffb01b58d46b1e4a874e20f9b484bb5dab46b53c468e50", 696),
    ("ui/button_borderless_light.png", "ui/button_borderless_light.png", "313b607889ba3d224cf599420087876ccb3f4572b304dc1ba6c25825f7d2c376", 131),
    ("ui/gear.png", "ui/gear.png", "e67c88fe5e446091b02696357c486e41b666fe6efef909da7573a048215ddff4", 310),
    ("ui/interact.png", "ui/interact.png", "db7dbe03bab193c907987ebb386f955920a4e1b077ccd96532bd0b88aa22a965", 2958),
    ("ui/interact_pressed.png", "ui/interact_pressed.png", "6ac8b9d8f3f1a74e43d93362644e03e5bbf5a5a0277148002aaed7b199a785d1", 273),
    ("ui/joystick_frame.png", "ui/joystick_frame.png", "286218c5385c4d0f63384637180bcf96d327dd3ffc94c380dc1f03fac21fc987", 3256),
    ("ui/joystick_knob.png", "ui/joystick_knob.png", "31a00ef5aa2c829a8afca3e00716687a593fa5d7973d14f4cdf7d97ea94bea73", 215),
    ("ui/jump.png", "ui/jump.png", "fe455f0193dd2061cace38f46815e417108a0155a39b107f5b68eccac9e0db9b", 696),
    ("ui/jump_pressed.png", "ui/jump_pressed.png", "bfae2246af37c35f89f41b73b7c33b44d8c9409882dbf5d44d7c5a51cb6d7c8c", 696),
    ("ui/more-dots.png", "ui/more-dots.png", "19bd1876dbcdfea5d7697dead0eb89083dce16428454540da46c03f42612f106", 125),
    ("ui/pause_icon.png", "ui/pause_icon.png", "d0fe7ac313eb4096054c02876a88b4f93ffda76b64f94d99a6c23518bc3ca817", 142),
    ("ui/slider_background.png", "ui/slider_background.png", "2b073c092b631fd3ed3fadbf75d63445de04a8d4eb632ab5f931e55ea225736d", 80),
    ("ui/slider_button_default.png", "ui/slider_button_default.png", "6bb35793c1b8ff4be20d8530f5c2e48971eecab5b6b108fbbe646894dc5ca546", 132),
    ("ui/sneak.png", "ui/sneak.png", "2fcc63048e74cb4eb4c4e52e0de6312b48fd54b9626a347f1aece13b1d8a9229", 696),
    ("ui/sneak_pressed.png", "ui/sneak_pressed.png", "883b1820840a7188c8c5f2bf8c8d8cf9fe4fe0ee926c5fbac3dc693766538882", 696),
    ("ui/sprint.png", "ui/sprint.png", "9e5abcb76a60d34ecfe291b19c66008a525844ecb20434ec66a91b0294e4775b", 696),
    ("ui/sprint_pressed.png", "ui/sprint_pressed.png", "de862fd3122540d9fa73fb8dd8e68ad79295fe08a78ae79d5b1837ae3eeb55da", 696),
    ("ui/text_label_box.png", "ui/text_label_box.png", "3e97f09cef95d5d42d557d4971233a46f12a0e754a6c0e445dfb8f56a5b13b42", 74),
    ("ui/wysiwyg_reset.png", "ui/wysiwyg_reset.png", "497913d80541ea6bbabcf01b3fb52c80753c38d1686f18a53560be75d8e6c49f", 680),
    ("LICENSE.md", "LICENSE.md", "ca18c0dede68ce24ea1cd6f9df0813579b6f9f979787983a50baec99345f975d", 222),
]


# Zeryth: Starling's generated utility-button sprites (pause, inventory,
# settings; normal and pressed), produced exactly as Starling's bedrock_touch.rs
# + hud/atlas/starling.rs android_utility_sprites do: the bedrock ui/sprint.png
# and ui/sprint_pressed.png plates with their icon blanked, the glyphs stamped in
# black (ink 230 pressed), and alpha 204/255 for pause/settings. MIT for the
# glyphs and drawn layout (Starling contributors); the plate is Mojang's (see
# LICENSE.md above). 22x22 each.
STARLING_UTILITY = [
    ("zeryth/pause.png", "b1fd8dc8e400d33f2ccbb4d0cc97b7335734f281a84341250f05a475b1746c03",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAAlklEQVR42u2VsQ3DIBBF3yGGYJAMxRiMwQxOEQ/ixlKGIEW8wrm1HZRE4UjlXwEHT19fp0NUFRGZMJSqXgSYAGKMJtCcMwDOErpl+WMhhPATsJSy2zsLaO2to5P8u2JK6WVdO6upm+MTfIIb+vib3v1/FMdB0jKE/KcLTY5LeZhFMAzXveN5vttnPI43M+CyPAGQXp/pCmWmNSg0isXNAAAAAElFTkSuQmCC"),
    ("zeryth/pause_pressed.png", "f6ab6fba6b4eb4a491e782fcf2c2578edf5142d455e27976a50e1836f2cb6cb1",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAAoElEQVR42u2Vyw3DIBBE3yKKoYAU4wo4OB1RATnFhbgAWrCiuIXNLR+LOEq85OQ5AQtPo9VoEVWlhTyAiIyWUFU9CDAC5JxNoF3XAeAsoc8svyyUUn4ChhBe9s4CWnvraCS/Vowx3tcppbdnNTVzvIN38Jc5ruV0Lbv/b8VykGwZQv7ThU2Ocz6ZtaDvjw/Hw3Bmmi4m4Hm+AiCq2uTPuwGUHTPNcOMlogAAAABJRU5ErkJggg=="),
    ("zeryth/inventory.png", "1c2e76664d6f06ed2d14378de1d69222985602a8fae92ab13a31bed8f7a2cac4",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAAl0lEQVR42u2VwQnDMAxFn0yG8IgeQ2NohvTQrBLoEM6hWUE9lEISCim1klN0E5IfH/EtibsjIk5guLsI4ACllBComQGQIqFLVrct5Jz/AtZaV3mKgH57mzgoLvA+WFVR1Z/z0xQL4B9Tt9ht6WUzu1xxNni7SFqWULfX0KS41ilsBH1/Wysex0f8jIfhHgac5+f75x11TF8fxTxV8NWxzQAAAABJRU5ErkJggg=="),
    ("zeryth/inventory_pressed.png", "9918bf540e1b5651114bc0863041294ab1c56019ed4fb8cc0af3d61d9fd6edc7",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAAl0lEQVR42u3VwQnDMAyF4V/Gw3iFQAfRBDqki7l7FLKCt1EPpTQNhZRazim+CdsfwjxkcXdGrAwgIqG6u4sADlBrDUFVFYAUia6tvN1orf0FllI+6hSBfrubGLROeB82M8zs5/qwjgXwV6h74rbOsqqeqTga3g6SniGU9w50dVzrLewJ5vn6zjHANF1C4GW5P2F3H/LnPQCxkDTxNfMAUgAAAABJRU5ErkJggg=="),
    ("zeryth/settings.png", "c465732ee56b63b97f0f258ad2392ad9578401b07011a2aa442789a5e1869e97",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAAv0lEQVR42sWVwQ3DIAxFvyOGYJAOlTE8BjOkh2aQXCJ1CHpoVnBPlQgCQ1On5QQyPH2+jSERAREtMBwiciEACwCM42gCDSEAAAZLaMpyecB7fwgYY9ytXQ+UmYvz/GwKH2oKmLkK0WIqWFPYo15V/O1oKk6vrqlvgnNAy4oa/LdWnAK2ssL1Ju/Tev5fuR19IC5vJO9+oR0qxdQmVNqQt9VSvGpFjA8zb6fpule8rnf75M3zzQy4bU8AAJ31mb4Aq5dqmlQC3FEAAAAASUVORK5CYII="),
    ("zeryth/settings_pressed.png", "47e1d209d379db16cb3be6032e07ae48c8b844613d223e477beef67bc7769fd9",
     "iVBORw0KGgoAAAANSUhEUgAAABYAAAAWCAYAAADEtGw7AAAA00lEQVR42sWV0Q3DIAxED8QwDNBhmMAf6UZMQL+aQTIAK0RVs4L7lxYXTKWSFgmJ6MwLOk7GMDOOGA4AjDHLSCgznwyABQBSSkOgIQQAgB0JfWU5KeSc34qJaF/HGKtA733xbVtQIiqA8kdSkweyrY21dU/rgkeMKlj6GGPcp1angqV/Gky7h99acQhYeqmlouZ70Su0uGmxIqIm+H9x01Khxc21BG2TplXB3vtqE/oEJJuQ6xV85XFKl2GXNk3n54nn+Yp1vQ0Bb9sdAGCY+ZA37wHUGWZX2zJuMgAAAABJRU5ErkJggg=="),
]
def main() -> int:
    root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "horizon-prepared/26.4.1")
    target = root / "assets/minecraft/textures/gui/bedrock"
    ok = 0
    fetched = 0
    total = 0
    for path, source, sha, size in FILES:
        dest = target / path
        if dest.is_file():
            data = dest.read_bytes()
            if len(data) == size and hashlib.sha256(data).hexdigest() == sha:
                ok += 1
                total += size
                continue
        if source == "LICENSE.md":
            url = BASE + "LICENSE.md"
        elif source.startswith("../../"):
            url = BASE + source[6:]
        else:
            url = BASE + "resource_pack/textures/" + source
        try:
            data = fetch(url)
        except Exception as error:
            print(f"fetch failed: {path}: {error}")
            return 1
        time.sleep(0.15)
        if len(data) != size or hashlib.sha256(data).hexdigest() != sha:
            print(f"checksum mismatch: {path}")
            return 1
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)
        fetched += 1
        ok += 1
        total += size
        print(f"fetched {path} ({size} B)")
    # Starling's own previews of the utility buttons (embedded: see the table).
    import base64
    for path, sha, encoded in STARLING_UTILITY:
        data = base64.b64decode(encoded)
        if hashlib.sha256(data).hexdigest() != sha:
            print(f"embedded checksum mismatch: {path}")
            return 1
        dest = target / path
        if not (dest.is_file() and dest.read_bytes() == data):
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
            fetched += 1
        ok += 1
        total += len(data)
    # Version marker for the Android launcher: existing installs whose
    # horizon-resources.json is already present still need this overlay subtree
    # copied from the APK; the marker makes that check cheap and lets an
    # interrupted copy resume (missing files are re-copied, present ones kept).
    # Bump the suffix when the bundled overlay gains files: HorizonDownloads
    # invalidates horizon-data.bin on a marker change and re-downloads the pack.
    marker = f"bedrock-{REVISION}+starling-touch-v2\n"
    (target / "zeryth-touch-overlay.txt").write_text(marker)
    print(
        f"touch textures ok={ok} fetched={fetched} total_bytes={total} "
        f"expected={len(FILES) + len(STARLING_UTILITY)} marker={marker.strip()}"
    )
    return 0 if ok == len(FILES) + len(STARLING_UTILITY) else 1


if __name__ == "__main__":
    raise SystemExit(main())
