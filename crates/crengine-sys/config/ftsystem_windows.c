/* FreeType's ftsystem.c for Windows, where fopen() reads a path in the system's
   code page: crengine passes a font's path in UTF-8. */
#include <windows.h>

#include <ft2build.h>
#include FT_CONFIG_STANDARD_LIBRARY_H

static FILE* open_utf8( const char* path, const char* mode )
{
  wchar_t  wide_path[1024];
  wchar_t  wide_mode[8];

  if ( !MultiByteToWideChar( CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, wide_path, 1024 ) ||
       !MultiByteToWideChar( CP_UTF8, 0, mode, -1, wide_mode, 8 ) )
    return NULL;
  return _wfopen( wide_path, wide_mode );
}

#undef  ft_fopen
#define ft_fopen  open_utf8

#include "../../../third_party/freetype/src/base/ftsystem.c"
