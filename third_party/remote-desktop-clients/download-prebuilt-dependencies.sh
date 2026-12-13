#!/bin/bash

DIR=$(dirname $0)
pushd $DIR

DEPVER=17

if which wget
then
  wget -c https://github.com/iiordanov/remote-desktop-clients/releases/download/dependencies/remote-desktop-clients-libs-${DEPVER}.tar.gz
else
  curl -L https://github.com/iiordanov/remote-desktop-clients/releases/download/dependencies/remote-desktop-clients-libs-${DEPVER}.tar.gz -o remote-desktop-clients-libs-${DEPVER}.tar.gz
fi

rm -rf remoteClientLib/jni/libs/deps/FreeRDP/
mkdir -p remoteClientLib/jni/libs/deps/FreeRDP/

tar xf remote-desktop-clients-libs-${DEPVER}.tar.gz

# AGP 9 rejects the legacy proguard-android.txt default. The dependency archive
# predates that change, so normalize it during every restore instead of committing
# the 160+ MB generated dependency tree.
FREE_RDP_BUILD=remoteClientLib/jni/libs/deps/FreeRDP/client/Android/Studio/freeRDPCore/build.gradle
if [ -f "$FREE_RDP_BUILD" ]; then
  sed -i "s/proguard-android\.txt/proguard-android-optimize.txt/g" "$FREE_RDP_BUILD"
fi

# The archive contains upstream FreeRDP sources, while this repository's
# remote client expects the glyph-cache field added by this tracked patch.
FREE_RDP_BOOKMARK=remoteClientLib/jni/libs/deps/FreeRDP/client/Android/Studio/freeRDPCore/src/main/java/com/freerdp/freerdpcore/domain/BookmarkBase.java
if [ -f "$FREE_RDP_BOOKMARK" ] && ! grep -q 'setGlyphCache' "$FREE_RDP_BOOKMARK"; then
  patch -s -p1 -d remoteClientLib/jni/libs/deps/FreeRDP \
    < remoteClientLib/jni/libs/19_freerdp_add_glyph_cache_to_bookmark.patch
fi

if [ ! -d remoteClientLib/src/main/jniLibs -a -d remoteClientLib/libs/ ]
then
  rm -f remoteClientLib/src/main/jniLibs
  cp -a remoteClientLib/libs/ remoteClientLib/src/main/jniLibs/
fi

echo "Done downloading and extracting dependencies."
popd
