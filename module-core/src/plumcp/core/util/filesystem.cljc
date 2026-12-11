;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.util.filesystem
  "Filesystem utility functions."
  #?(:cljs (:require
            ["fs" :as fs]
            ["path" :as path]
            [clojure.string :as str])
     :clj (:require
           [clojure.java.io :as io]
           [clojure.string :as str]))
  #?(:clj (:import
           [java.io File]
           [java.nio.file Files LinkOption Path])))


#?(:clj
   (def empty-link-options (make-array LinkOption 0)))


(defn as-path
  "Turn string path into a path object to work with."
  ^Path [path]
  #?(:cljs path
     :clj (if (instance? Path path)
            path
            (Path/of path (make-array String 0)))))


(defn relative-path
  "Find the relative path from a source path to a destination path."
  [from-path to-path]
  (-> #?(:cljs (.relative path from-path to-path)
         :clj (Path/.relativize (as-path from-path) (as-path to-path)))
      (str/replace "\\" "/")))


(defn is-file?
  "Return true if specified filename is a regular file, false otherwise.
   Returns false (instead of throwing) when the path does not exist,
   mirroring Clojure's (.isFile file-object). Follows symbolic links."
  [filename]
  #?(:cljs (try
             (.isFile (.statSync fs filename))
             (catch :default _
               false))
     :clj (Files/isRegularFile (as-path filename) empty-link-options)))


(defn is-directory?
  "Return true if specified filename is a directory, false otherwise.
   Returns false (instead of throwing) when the path does not exist,
   mirroring Clojure's (.isFile file-object). Follows symbolic links."
  [filename]
  #?(:cljs (try
             (.isDirectory (.statSync fs filename))
             (catch :default _
               false))
     :clj (Files/isDirectory (as-path filename) empty-link-options)))


(defn is-symbolic-link?
  "Return true if specified filename is a symbolic link, false
   otherwise. Returns false (instead of throwing) when the path
   does not exist, mirroring Clojure's (.isSymbolicLink path).
   Does not follow symbolic links."
  [filename]
  #?(:cljs (try
             (.isSymbolicLink (.lstatSync fs filename))
             (catch :default _
               false))
     :clj (Files/isSymbolicLink (as-path filename))))


(defn file-size
  "Return the size of the given file in bytes.
   Follows symbolic links."
  [filename]
  #?(:cljs (.-size (.statSync fs filename))
     :clj (Files/size (as-path filename))))


(defn directory-entries
  "Return a list of entries in given directory."
  [dir]
  #?(:cljs (-> (.readdirSync fs dir)
               js->clj
               vec)
     :clj (-> (File/.list (io/file dir))
              vec)))


#?(:cljs
   (defn file-seq
     "Returns a lazy sequence of java.io.File-like paths
      rooted at `dir`, including the root itself."
     [dir]
     (letfn [(walk [p]
               (lazy-seq
                (cons p
                      (when (try
                              (.isDirectory (.statSync fs p))
                              (catch :default _
                                false))
                        (mapcat
                         (fn [name]
                           (walk (.join path p name)))
                         (.readdirSync fs p))))))]
       (walk dir))))


(defn recursive-directory-entries
  "Walk given directory recursively and return all directory entries."
  [dir]
  #?(:cljs (file-seq dir)
     :clj (->> (file-seq (io/file dir))
               (map str))))
