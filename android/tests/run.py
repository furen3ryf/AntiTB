#!/usr/bin/env python3
"""Run native policy tests; --sdk also compiles/resources/dex without signing or key access."""
import argparse
import importlib.util
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def run(*args):
    subprocess.run([str(value) for value in args], check=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--sdk', type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='antitb-android-qa-') as tmp:
        work = Path(tmp)
        policy = work / 'policy'
        policy.mkdir()
        run('javac', '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options', '-d', policy,
            ROOT / 'src/online/n3ryf/antitb/UpdatePolicy.java', ROOT / 'tests/UpdatePolicyTest.java')
        run('java', '-cp', policy, 'online.n3ryf.antitb.UpdatePolicyTest')
        run('javac','-encoding','UTF-8','--release','8','-d',policy,
            ROOT/'src/online/n3ryf/antitb/NavigationProgress.java',ROOT/'tests/NavigationProgressTest.java')
        run('java','-cp',policy,'online.n3ryf.antitb.NavigationProgressTest')
        if args.sdk:
            sdk = args.sdk.resolve()
            tools = next(path.parent for path in [sdk / 'build-tools/36.0.0/aapt2', *sorted(sdk.glob('build-tools/*/aapt2'))] if path.is_file())
            platform = next(path for path in [sdk / 'platforms/android-36/android.jar', *sorted(sdk.glob('platforms/*/android.jar')), *sorted(sdk.glob('platform/*/android.jar'))] if path.is_file())
            generated, classes, dex = work / 'gen', work / 'classes', work / 'dex'
            for path in (generated, classes, dex):
                path.mkdir()
            run(tools / 'aapt2', 'compile', '--dir', ROOT / 'res', '-o', work / 'resources.zip')
            run(tools / 'aapt2', 'link', '-o', work / 'resources.apk', '-I', platform, '--manifest', ROOT / 'AndroidManifest.xml', '--java', generated, work / 'resources.zip', '--min-sdk-version', '26', '--target-sdk-version', '36')
            spec = importlib.util.spec_from_file_location('android_build', ROOT / 'build.py')
            build = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(build)
            build.generate_build_config(ROOT / 'AndroidManifest.xml', generated)
            sources = sorted((ROOT / 'src').rglob('*.java')) + sorted(generated.rglob('*.java'))
            run('javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options', '-bootclasspath', os.pathsep.join(map(str, (platform, tools / 'core-lambda-stubs.jar'))), '-d', classes, *sources)
            run('jar', 'cf', work / 'classes.jar', '-C', classes, '.')
            run(tools / 'd8', '--min-api', '26', '--lib', platform, '--output', dex, work / 'classes.jar')
            print('Android resources, Java compilation and dex passed (unsigned; no signing identity accessed).')


if __name__ == '__main__':
    main()
