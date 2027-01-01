#!/usr/bin/env python3
"""Stage a pinned desktop bundle; apply only when explicitly requested."""
import argparse
import datetime
import os
from pathlib import Path
import runpy
import shutil
import subprocess

ROOT = Path(__file__).resolve().parent
PINS = {
    'dms-first-light': ('https://github.com/duxlabs-dev/dux-shell.git', '2db7646fe3ab47fddfdb8723f2da07d61a0d47ac'),
    'dms': ('https://github.com/duxlabs-dev/dux-shell.git', '52f8e6d44ec9b71078787df55e31fa548709e003'),
    'plugin': ('https://github.com/sgtaziz/dms-wallpaperengine.git', 'e96718f5038f54546311a239ef0f6622f15c515a'),
}


def run(*args):
    subprocess.run(args, check=True)


def checkout(name, cache):
    url, revision = PINS[name]
    target = cache/name
    if not target.exists():
        run('git', 'init', '-q', str(target))
        run('git', '-C', str(target), 'remote', 'add', 'origin', url)
    elif subprocess.check_output([
        'git', '-C', str(target), 'status', '--porcelain', '--untracked-files=all', '--ignored', '--ignore-submodules=none'
    ]):
        raise SystemExit(f'Local files or edits in {name} cache. Use a fresh --cache directory.')
    if subprocess.run(['git', '-C', str(target), 'cat-file', '-e', revision],
                      stderr=subprocess.DEVNULL).returncode != 0:
        run('git', '-C', str(target), 'fetch', '--depth=1', 'origin', revision)
    run('git', '-C', str(target), 'checkout', '--detach', revision)
    run('git', '-C', str(target), 'submodule', 'update', '--init', '--recursive', '--depth', '1')
    return target

def overlay(source, destination, home, shell_dir, *, profile_ui=True):
    for p in source.rglob('*'):
        rel = p.relative_to(source)
        if not p.is_file() or '__pycache__' in rel.parts:
            continue
        if not profile_ui and rel.parts[:2] == ('Modules', 'ControlCenter'):
            continue
        dest = destination / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(p.read_text().replace('@DMS_UI@', shell_dir).replace('@HOME@', str(home)))
        shutil.copymode(p, dest)


def patch(directory, filename):
    # A stage inside this checkout is a Git subdirectory. Without a discovery
    # boundary, git apply filters out paths above that prefix and exits successfully.
    env = os.environ.copy()
    for key in ('GIT_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE'):
        env.pop(key, None)
    env['GIT_CEILING_DIRECTORIES'] = str(directory.resolve().parent)
    subprocess.run(['git', 'apply', '--no-index', str(ROOT / 'patches' / filename)],
                   cwd=directory, env=env, check=True)


def render_paths(directory, paths, home):
    for rel in paths:
        path = directory / rel
        template = path.read_text()
        if '@HOME@' not in template:
            raise SystemExit(f'Missing patched template in {rel}. Check the pinned sources.')
        path.write_text(template.replace('@HOME@', str(home)))


def stage_desktop(stage, home, cache, variant, profile_ui):
    first_light = variant == 'first-light'
    shell_dir = '1.6.2-first-light' if first_light else '2.2.1'
    source = checkout('dms-first-light' if first_light else 'dms', cache)
    plugin = checkout('plugin', cache)
    shell = stage / '.local/share/dms-custom-ui' / shell_dir
    shutil.copytree(source / 'quickshell', shell, symlinks=False)
    overlay(ROOT / 'home', stage, home, shell_dir)
    if first_light:
        patch(shell, 'first-light.patch')
        render_paths(shell, ['Common/Theme.qml', 'Modules/DankDash/WallpaperTab.qml'], home)
        # Use the staged preset on first login, before the first theme switch.
        palette = runpy.run_path(str(ROOT / 'home/.local/share/first-light-login/palette.py'))
        palette['sync'](stage)
    ui = ROOT / 'overlays' / ('first-light' if first_light else 'dms')
    overlay(ui, shell, home, shell_dir, profile_ui=profile_ui)

    dest = stage / '.config/dms/plugins/linuxWallpaperEngine'
    shutil.copytree(plugin, dest, ignore=shutil.ignore_patterns('.git', 'screenshot.png'))
    patch(dest, 'wallpaper-plugin.patch')
    if first_light:
        patch(dest, 'wallpaper-on-demand.patch')
    render_paths(dest, ['LinuxWallpaperEnginePlugin.qml', 'js/CommandBuilder.js'], home)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--stage', type=Path, default=Path('./staged-home'))
    parser.add_argument('--home', type=Path, default=Path.home(), help='Home path rendered into templates')
    parser.add_argument('--cache', type=Path, default=Path.home()/'.cache/dotfiles-sources')
    parser.add_argument('--apply', action='store_true', help='Copy staged files into home with backups; never restart the session')
    parser.add_argument('--shell', choices=['first-light', 'dux'], default='first-light',
                        help='First Light on the 1.6.2 UI (default) or the 2.2.1 Dux UI')
    parser.add_argument('--profile-ui', action='store_true', help='Include the optional hardware bridge card')
    args = parser.parse_args()
    stage = args.stage.resolve()
    home = args.home.resolve()
    if stage == home or home in stage.parents:
        # A separate child stage is okay, but it must never be a managed config tree.
        if stage == home or any(x in stage.parts for x in ('.config', '.local')):
            parser.error('Use a separate staging directory')
    if stage.exists() and any(stage.iterdir()):
        parser.error('Staging directory must be empty')
    stage_desktop(stage, home, args.cache, args.shell, args.profile_ui)
    print(f'Staged desktop bundle: {stage}')
    if not args.apply:
        print('Review staged files. Nothing was installed or restarted.')
        return
    backup = home/'.local/state/dotfiles/backups'/datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f')
    for p in stage.rglob('*'):
        if not p.is_file():continue
        rel=p.relative_to(stage);target=home/rel
        if target.exists() or target.is_symlink():
            old=backup/rel;old.parent.mkdir(parents=True,exist_ok=True)
            if target.is_symlink():old.symlink_to(os.readlink(target));target.unlink()
            else:shutil.copy2(target,old)
        target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(p,target)
    (home/'Pictures/Wallpapers').mkdir(parents=True,exist_ok=True)
    print(f'Installed files. Previous files are backed up in {backup}')
    print('Reload the user services and log into Hyprland when ready.')

if __name__ == '__main__':main()
