;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.util.mime-type
  "Utility functions for MIME-type handling."
  (:require
   [clojure.string :as str]))


(def mime-types
  "Non exhaustive list of MIME types."
  {;; Text and documentation
   ".md"       "text/markdown"
   ".txt"      "text/plain"
   ".rst"      "text/plain"
   ".adoc"     "text/plain"
   ".log"      "text/plain"

   ;; Programming
   ".clj"      "text/plain"
   ".cljs"     "text/plain"
   ".cljc"     "text/plain"
   ".edn"      "text/plain"
   ".py"       "text/x-python"
   ".rb"       "text/x-ruby"
   ".go"       "text/x-go"
   ".java"     "text/x-java-source"
   ".sql"      "application/sql"
   ".sh"       "application/x-sh"
   ".bash"     "application/x-sh"
   ".php"      "application/x-httpd-php"
   ".lua"      "text/x-lua"

   ;; Configuration and data
   ".json"     "application/json"
   ".jsonl"    "application/x-ndjson"
   ".ndjson"   "application/x-ndjson"
   ".yaml"     "application/yaml"
   ".yml"      "application/yaml"
   ".toml"     "application/toml"
   ".xml"      "application/xml"
   ".csv"      "text/csv"
   ".tsv"      "text/tab-separated-values"
   ".graphql"  "application/graphql"
   ".gql"      "application/graphql"
   ".ipynb"    "application/x-ipynb+json"

   ;; Web
   ".html"     "text/html"
   ".htm"      "text/html"
   ".css"      "text/css"
   ".js"       "text/javascript"
   ".mjs"      "text/javascript"
   ".wasm"     "application/wasm"

   ;; Documents
   ".pdf"      "application/pdf"
   ".doc"      "application/msword"
   ".docx"     "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
   ".xls"      "application/vnd.ms-excel"
   ".xlsx"     "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
   ".ppt"      "application/vnd.ms-powerpoint"
   ".pptx"     "application/vnd.openxmlformats-officedocument.presentationml.presentation"
   ".rtf"      "application/rtf"
   ".epub"     "application/epub+zip"

   ;; Images
   ".png"      "image/png"
   ".jpg"      "image/jpeg"
   ".jpeg"     "image/jpeg"
   ".gif"      "image/gif"
   ".webp"     "image/webp"
   ".avif"     "image/avif"
   ".bmp"      "image/bmp"
   ".ico"      "image/vnd.microsoft.icon"
   ".tif"      "image/tiff"
   ".tiff"     "image/tiff"
   ".svg"      "image/svg+xml"

   ;; Audio
   ".mp3"      "audio/mpeg"
   ".wav"      "audio/wav"
   ".ogg"      "audio/ogg"
   ".opus"     "audio/ogg"
   ".aac"      "audio/aac"
   ".m4a"      "audio/mp4"
   ".flac"     "audio/flac"

   ;; Video
   ".mp4"      "video/mp4"
   ".webm"     "video/webm"
   ".mov"      "video/quicktime"
   ".avi"      "video/x-msvideo"
   ".mpeg"     "video/mpeg"
   ".ogv"      "video/ogg"
   ".mkv"      "video/x-matroska"

   ;; Archives
   ".zip"      "application/zip"
   ".gz"       "application/gzip"
   ".tar"      "application/x-tar"
   ".bz2"      "application/x-bzip2"
   ".xz"       "application/x-xz"
   ".7z"       "application/x-7z-compressed"
   ".rar"      "application/vnd.rar"
   ".zst"      "application/zstd"

   ;; Fonts
   ".woff"     "font/woff"
   ".woff2"    "font/woff2"
   ".ttf"      "font/ttf"
   ".otf"      "font/otf"})


(defn filename->mime-type
  "Detect and return MIME type based on filename (extension), or nil if
   unable to detect."
  [filename]
  (some->> (str/last-index-of filename ".")
           (subs filename)
           str/lower-case
           (get mime-types)))
