;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.util.yaml
  "YAML utility functions."
  (:require
   #?(:cljs ["yaml" :as yaml]
      :clj [clj-yaml.core :as yaml])
   #?(:cljs [plumcp.core.util :as u])))


(defn yaml-parse
  "Parse given string as YAML, returning a Clojure data structure."
  [^String payload]
  #?(:cljs (-> (yaml/parse payload)
               js->clj
               u/keywordize-keys-recursively)
     :clj (yaml/parse-string payload)))


(defn yaml-write
  "Generate YAML string from given Clojure data structure."
  ^String [data]
  #?(:cljs (->> (u/stringify-keys-recursively data)
                clj->js
                yaml/stringify)
     :clj (yaml/generate-string data)))
