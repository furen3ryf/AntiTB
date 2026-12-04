#!/usr/bin/env python3
"""Build the dependency-free Android client with the installed official SDK tools."""
import argparse
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import zipfile
import xml.etree.ElementTree as ET

def run(*args,**kwargs):subprocess.run([str(a) for a in args],check=True,**kwargs)

def generate_build_config(manifest,generated):
    release=ET.parse(manifest).getroot();ns='{http://schemas.android.com/apk/res/android}'
    package=release.attrib['package'];version=release.attrib[ns+'versionName'];code=release.attrib[ns+'versionCode']
    if not re.fullmatch(r'[a-zA-Z_]\w*(?:\.[a-zA-Z_]\w*)+',package) or not re.fullmatch(r'(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)',version) or not re.fullmatch(r'[1-9]\d*',code):
        raise ValueError('Invalid Android release manifest')
    target=generated/Path(*package.split('.'))/'BuildConfig.java';target.parent.mkdir(parents=True,exist_ok=True)
    target.write_text('package '+package+';\nfinal class BuildConfig {\n'
        '    static final String APPLICATION_ID="'+package+'";\n'
        '    static final String VERSION_NAME="'+version+'";\n'
        '    static final long VERSION_CODE='+code+'L;\n}\n',encoding='utf-8')
    return target

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--sdk',required=True);parser.add_argument('--output',required=True)
    parser.add_argument('--create-release-key',action='store_true',help='Explicitly create a publisher identity for a brand-new application only')
    args=parser.parse_args()
    root=Path(__file__).resolve().parent;sdk=Path(args.sdk).resolve();output=Path(args.output).resolve()
    # Fail before any build work. A different signing identity cannot update installed clients.
    signing=Path.home()/'.local/share/antitb-signing';password=signing/'password';keystore=signing/'release.jks'
    identity_present=password.is_file() and keystore.is_file() and password.stat().st_size>0 and keystore.stat().st_size>0
    if not identity_present and (not args.create_release_key or password.exists() or keystore.exists()):
        parser.error('Existing release signing key required: restore release.jks and password on this build host. --create-release-key is only for a brand-new publisher identity.')
    tool_candidates=[sdk/'build-tools/36.0.0/aapt2',*sorted(sdk.glob('build-tools/*/aapt2'))]
    platform_candidates=[sdk/'platforms/android-36/android.jar',*sorted(sdk.glob('platforms/*/android.jar')),*sorted(sdk.glob('platform/*/android.jar'))]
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
    generate_build_config(root/'AndroidManifest.xml',build/'gen')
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
    if not identity_present:
        signing.mkdir(parents=True,exist_ok=True);signing.chmod(0o700)
        password.write_text(secrets.token_urlsafe(48));password.chmod(0o600)
    env={**os.environ,'ANTITB_SIGNING_PASSWORD':password.read_text().strip()}
    if not identity_present:
        run('keytool','-genkeypair','-keystore',keystore,'-storepass:env','ANTITB_SIGNING_PASSWORD','-keypass:env','ANTITB_SIGNING_PASSWORD','-alias','antitb-release','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=AntiTB, OU=Mobile, O=n3ryf.online',env=env)
        keystore.chmod(0o600)
    output.parent.mkdir(parents=True,exist_ok=True)
    run(tools/'apksigner','sign','--ks',keystore,'--ks-key-alias','antitb-release','--ks-pass','env:ANTITB_SIGNING_PASSWORD','--out',output,build/'aligned.apk',env=env)
    run(tools/'apksigner','verify','--verbose','--print-certs',output)
    run(tools/'aapt2','dump','badging',output)
    print('APK:',output,'bytes:',output.stat().st_size)

if __name__=='__main__':main()
