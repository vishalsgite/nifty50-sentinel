"""Compile the offline fixture against the exact Maven verification class path."""
import os
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET


def run():
    root = Path("var/09b")
    root.mkdir(parents=True, exist_ok=True)
    test = next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp = ET.parse(test).find(".//property[@name='java.class.path']").get("value")
    args = root/"classpath.args"
    args.write_text('-classpath "'+root.as_posix()+os.pathsep+cp.replace("\\", "/")+'"')
    subprocess.run(["javac", "@"+str(args), "-proc:none", "-d", root, "indexlab/IndexPanel.java"], check=True)
    for mode in ([], ["mutate"]):
        subprocess.run(["java", "@"+str(args), "-Xmx1g", "com.zerored.sentinel.basket.IndexPanel", *mode], check=True)


if __name__ == "__main__":
    run()
