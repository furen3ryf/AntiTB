#!/usr/bin/env python3
"""Build the dependency-free Android client with the installed official SDK tools."""
import argparse
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import zipfile

def run(*args,**kwargs):subprocess.run([str(a) for a in args],check=True,**kwargs)

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--sdk',required=True);parser.add_argument('--output',required=True);args=parser.parse_args()
    root=Path(__file__).resolve().parent;sdk=Path(args.sdk).resolve();output=Path(args.output).resolve()
    tool_candidates=[sdk/'build-tools/36.0.0/aapt2',*sorted(sdk.glob('build-tools/*/aapt2'))]
    platform_candidates=[sdk/'platforms/android-36/android.jar',*sorted(sdk.glob('platform/*/android.jar'))]
    executable=next((path for path in tool_candidates if path.is_file()),None)
    platform=next((path for path in platform_candidates if path.is_file()),None)
    if executable is None or platform is None:parser.error('Install Android SDK Platform 36 and Build Tools 36.0.0, or pass the existing build-host SDK directory.')
    tools=executable.parent
    build=root/'build';build.mkdir(exist_ok=True)
    for name in ('gen','classes','dex'):
        directory=build/name
        if directory.exists():
            assert directory.resolve().parent==build.resolve()
            shutil.rmtree(directory)
        directory.mkdir()
    run(tools/'aapt2','compile','--dir',root/'res','-o',build/'resources.zip')
    run(tools/'aapt2','link','-o',build/'resources.apk','-I',platform,'--manifest',root/'AndroidManifest.xml','--java',build/'gen',build/'resources.zip','--min-sdk-version','26','--target-sdk-version','36')
    sources=sorted((root/'src').rglob('*.java'))+sorted((build/'gen').rglob('*.java'))
    bootclasspath=os.pathsep.join([str(platform),str(tools/'core-lambda-stubs.jar')])
    run('javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',bootclasspath,'-d',build/'classes',*sources)
    run('jar','cf',build/'classes.jar','-C',build/'classes','.')
    run(tools/'d8','--min-api','26','--lib',platform,'--output',build/'dex',build/'classes.jar')
    shutil.copyfile(build/'resources.apk',build/'unsigned.apk')
    with zipfile.ZipFile(build/'unsigned.apk','a') as apk:
        for dex in (build/'dex').glob('*.dex'):apk.write(dex,dex.name,compress_type=zipfile.ZIP_STORED)
    run(tools/'zipalign','-p','-f','4',build/'unsigned.apk',build/'aligned.apk')
    # The release key stays on the build host, outside source archives and public files.
    signing=Path.home()/'.local/share/antitb-signing';signing.mkdir(parents=True,exist_ok=True);signing.chmod(0o700)
    password=signing/'password';keystore=signing/'release.jks'
    if not password.exists():password.write_text(secrets.token_urlsafe(48));password.chmod(0o600)
    env={**os.environ,'ANTITB_SIGNING_PASSWORD':password.read_text().strip()}
    if not keystore.exists():
        run('keytool','-genkeypair','-keystore',keystore,'-storepass:env','ANTITB_SIGNING_PASSWORD','-keypass:env','ANTITB_SIGNING_PASSWORD','-alias','antitb-release','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=AntiTB, OU=Mobile, O=n3ryf.online',env=env)
        keystore.chmod(0o600)
    output.parent.mkdir(parents=True,exist_ok=True)
    run(tools/'apksigner','sign','--ks',keystore,'--ks-key-alias','antitb-release','--ks-pass','env:ANTITB_SIGNING_PASSWORD','--out',output,build/'aligned.apk',env=env)
    run(tools/'apksigner','verify','--verbose','--print-certs',output)
    run(tools/'aapt2','dump','badging',output)
    print('APK:',output,'bytes:',output.stat().st_size)

if __name__=='__main__':main()
