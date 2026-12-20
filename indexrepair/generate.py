"""Compile the offline fixture against the exact Maven verification class path."""
import os
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET


def run():
    root = Path("var/09b-r")
    root.mkdir(parents=True, exist_ok=True)
    test = next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp = ET.parse(test).find(".//property[@name='java.class.path']").get("value")
    args = root/"classpath.args"
    args.write_text('-classpath "'+root.as_posix()+os.pathsep+cp.replace("\\", "/")+'"')
    import json
    config = json.loads(Path("indexrepair/protocol.json").read_bytes())
    previous = json.loads(Path("indexlab/protocol.json").read_bytes())
    source = Path("indexlab/IndexPanel.java").read_text()
    for key,seed in config["seeds"].items():
        source = source.replace(str(previous["seeds"][key]),str(seed))
    source = source.replace("var/09b/","var/09b-r/").replace(previous["schema"],config["schema"])
    source = source.replace("pennies[33][0]+=7900;", """pennies[33][2]+=7900;
                    if(args.length==1 && args[0].equals("hidden")) {
                        pennies[31][0]+=1900;
                        pennies[31][N]+=250000;
                    }""").replace('?"-mutated"', '?"-"+args[0]')
    fixture = root/"IndexPanel.java"
    fixture.write_text(source)
    subprocess.run(["javac", "@"+str(args), "-proc:none", "-d", root, fixture], check=True)
    for mode in ([], ["mutate"], ["hidden"]):
        subprocess.run(["java", "@"+str(args), "-Xmx1g", "com.zerored.sentinel.basket.IndexPanel", *mode], check=True)


if __name__ == "__main__":
    run()
