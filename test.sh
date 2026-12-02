#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME}"
rm -rf tests/build
mkdir -p tests/build
find tests/stubs tests/com -name '*.java' > tests/build/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d tests/build @tests/build/sources.txt src/com/alphashare/{Media,ShareServer,ImageMeta,Thumbs,DirectStarter}.java
"$JAVA_HOME/bin/java" -cp tests/build com.alphashare.ServerTest
"$JAVA_HOME/bin/java" -cp tests/build com.alphashare.MediaTest
"$JAVA_HOME/bin/java" -cp tests/build com.alphashare.DirectStarterTest
