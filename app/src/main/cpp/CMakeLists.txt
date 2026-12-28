cmake_minimum_required(VERSION 3.22)
project(kitapocr_native C CXX)

# NATIVE_SRC: Gradle'ın indirip açtığı Tesseract 5.5.0 ve Leptonica 1.84.1 kaynak klasörü
set(NATIVE_SRC "" CACHE PATH "Tesseract/Leptonica kaynak klasörü")
set(LEPT ${NATIVE_SRC}/leptonica-1.84.1)
set(TESS ${NATIVE_SRC}/tesseract-5.5.0)
if(NOT EXISTS ${LEPT}/src/allheaders.h OR NOT EXISTS ${TESS}/include/tesseract/baseapi.h)
  message(FATAL_ERROR "Native kaynaklar bulunamadı: ${NATIVE_SRC}")
endif()

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ---- üretilen başlıklar
set(GEN ${CMAKE_BINARY_DIR}/gen)
file(MAKE_DIRECTORY ${GEN}/tesseract ${GEN}/leptonica)
file(WRITE ${GEN}/endianness.h "#ifndef L_LITTLE_ENDIAN\n#define L_LITTLE_ENDIAN\n#endif\n")
file(READ ${TESS}/include/tesseract/version.h.in VERSION_IN)
string(REPLACE "@GENERIC_MAJOR_VERSION@" "5" VERSION_IN "${VERSION_IN}")
string(REPLACE "@GENERIC_MINOR_VERSION@" "5" VERSION_IN "${VERSION_IN}")
string(REPLACE "@GENERIC_MICRO_VERSION@" "0" VERSION_IN "${VERSION_IN}")
string(REPLACE "@PACKAGE_VERSION@" "5.5.0" VERSION_IN "${VERSION_IN}")
file(WRITE ${GEN}/tesseract/version.h "${VERSION_IN}")

if(IOS)
  set(LEPT_OS "-DOS_IOS")
else()
  set(LEPT_OS "-DANDROID_BUILD")
endif()

# ---- Leptonica (görüntü kodek kütüphaneleri olmadan; yalnızca ham piksel işleme)
file(GLOB LEPT_SRCS ${LEPT}/src/*.c)
list(FILTER LEPT_SRCS EXCLUDE REGEX "leptwin\\.c$")
set_source_files_properties(${LEPT_SRCS} PROPERTIES COMPILE_FLAGS
  "${LEPT_OS} -DNO_CONSOLE_IO -DHAVE_LIBJPEG=0 -DHAVE_LIBTIFF=0 -DHAVE_LIBPNG=0 -DHAVE_LIBZ=0 -DHAVE_LIBGIF=0 -DHAVE_LIBUNGIF=0 -DHAVE_LIBWEBP=0 -DHAVE_LIBWEBP_ANIM=0 -DHAVE_LIBJP2K=0 -DHAVE_FMEMOPEN=1 -DHAVE_FSTATAT=0 -w")

# ---- Tesseract (yalnızca LSTM motoru)
set(TESS_DIRS api ccmain ccstruct ccutil classify cutil dict lstm textord viewer wordrec)
set(TESS_SRCS "")
foreach(d ${TESS_DIRS})
  file(GLOB s ${TESS}/src/${d}/*.cpp)
  list(APPEND TESS_SRCS ${s})
endforeach()
set(TESS_LEGACY
  ${TESS}/src/ccmain/adaptions.cpp
  ${TESS}/src/ccmain/docqual.cpp
  ${TESS}/src/ccmain/equationdetect.cpp
  ${TESS}/src/ccmain/fixspace.cpp
  ${TESS}/src/ccmain/fixxht.cpp
  ${TESS}/src/ccmain/osdetect.cpp
  ${TESS}/src/ccmain/par_control.cpp
  ${TESS}/src/ccmain/recogtraining.cpp
  ${TESS}/src/ccmain/superscript.cpp
  ${TESS}/src/ccmain/tessbox.cpp
  ${TESS}/src/ccmain/tfacepp.cpp
  ${TESS}/src/ccstruct/fontinfo.cpp
  ${TESS}/src/ccstruct/params_training_featdef.cpp
  ${TESS}/src/ccutil/ambigs.cpp
  ${TESS}/src/ccutil/bitvector.cpp
  ${TESS}/src/ccutil/indexmapbidi.cpp
  ${TESS}/src/classify/adaptive.cpp
  ${TESS}/src/classify/adaptmatch.cpp
  ${TESS}/src/classify/blobclass.cpp
  ${TESS}/src/classify/cluster.cpp
  ${TESS}/src/classify/clusttool.cpp
  ${TESS}/src/classify/cutoffs.cpp
  ${TESS}/src/classify/featdefs.cpp
  ${TESS}/src/classify/float2int.cpp
  ${TESS}/src/classify/fpoint.cpp
  ${TESS}/src/classify/intfeaturespace.cpp
  ${TESS}/src/classify/intfx.cpp
  ${TESS}/src/classify/intmatcher.cpp
  ${TESS}/src/classify/intproto.cpp
  ${TESS}/src/classify/kdtree.cpp
  ${TESS}/src/classify/mf.cpp
  ${TESS}/src/classify/mfoutline.cpp
  ${TESS}/src/classify/mfx.cpp
  ${TESS}/src/classify/normfeat.cpp
  ${TESS}/src/classify/normmatch.cpp
  ${TESS}/src/classify/ocrfeatures.cpp
  ${TESS}/src/classify/outfeat.cpp
  ${TESS}/src/classify/picofeat.cpp
  ${TESS}/src/classify/protos.cpp
  ${TESS}/src/classify/shapeclassifier.cpp
  ${TESS}/src/classify/shapetable.cpp
  ${TESS}/src/classify/tessclassifier.cpp
  ${TESS}/src/classify/trainingsample.cpp
  ${TESS}/src/dict/permdawg.cpp
  ${TESS}/src/dict/hyphen.cpp
  ${TESS}/src/wordrec/associate.cpp
  ${TESS}/src/wordrec/chop.cpp
  ${TESS}/src/wordrec/chopper.cpp
  ${TESS}/src/wordrec/drawfx.cpp
  ${TESS}/src/wordrec/findseam.cpp
  ${TESS}/src/wordrec/gradechop.cpp
  ${TESS}/src/wordrec/language_model.cpp
  ${TESS}/src/wordrec/lm_consistency.cpp
  ${TESS}/src/wordrec/lm_pain_points.cpp
  ${TESS}/src/wordrec/lm_state.cpp
  ${TESS}/src/wordrec/outlines.cpp
  ${TESS}/src/wordrec/params_model.cpp
  ${TESS}/src/wordrec/pieces.cpp
  ${TESS}/src/wordrec/plotedges.cpp
  ${TESS}/src/wordrec/render.cpp
  ${TESS}/src/wordrec/segsearch.cpp
  ${TESS}/src/wordrec/wordclass.cpp
  ${TESS}/src/arch/intsimdmatrix.cpp
  ${TESS}/src/arch/dotproductavx.cpp)
list(REMOVE_ITEM TESS_SRCS ${TESS_LEGACY})
list(APPEND TESS_SRCS ${TESS}/src/arch/dotproduct.cpp ${TESS}/src/arch/intsimdmatrix.cpp ${TESS}/src/arch/simddetect.cpp)
if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a" OR (IOS AND CMAKE_OSX_ARCHITECTURES STREQUAL "arm64"))
  list(APPEND TESS_SRCS ${TESS}/src/arch/dotproductneon.cpp ${TESS}/src/arch/intsimdmatrixneon.cpp)
  set(ARCH_DEFS -DHAVE_NEON)
endif()
set_source_files_properties(${TESS_SRCS} PROPERTIES COMPILE_FLAGS "-w")

option(HOST_TEST "Ana makine doğrulama çalıştırılabilirini derle" OFF)
if(HOST_TEST)
  add_executable(kitapocr_tess host_test.cpp ${LEPT_SRCS} ${TESS_SRCS})
elseif(IOS)
  add_library(kitapocr_tess STATIC tess_c.cpp ${LEPT_SRCS} ${TESS_SRCS})
else()
  add_library(kitapocr_tess SHARED tess_jni.cpp ${LEPT_SRCS} ${TESS_SRCS})
endif()
target_include_directories(kitapocr_tess PRIVATE
  ${GEN} ${GEN}/tesseract ${LEPT}/src
  ${TESS}/include ${TESS}/src/api ${TESS}/src/arch ${TESS}/src/ccmain ${TESS}/src/ccstruct ${TESS}/src/ccutil
  ${TESS}/src/classify ${TESS}/src/cutil ${TESS}/src/dict ${TESS}/src/lstm ${TESS}/src/textord ${TESS}/src/viewer ${TESS}/src/wordrec)
target_compile_definitions(kitapocr_tess PRIVATE
  PACKAGE_VERSION="5.5.0" GRAPHICS_DISABLED DISABLED_LEGACY_ENGINE _USE_MATH_DEFINES
  TESSERACT_DISABLE_DEBUG_FONTS=1 ${ARCH_DEFS})
target_compile_options(kitapocr_tess PRIVATE -O3 -ffunction-sections -fdata-sections -fvisibility=hidden)
if(ANDROID)
  target_link_options(kitapocr_tess PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
endif()
if(ANDROID)
  target_link_libraries(kitapocr_tess log m)
elseif(NOT IOS)
  target_link_libraries(kitapocr_tess m pthread)
endif()
