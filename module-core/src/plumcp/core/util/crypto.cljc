;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.util.crypto
  "Crypto utility functions."
  #?(:cljs (:require
            [plumcp.core.util :as u])
     :clj (:import
           [java.nio.charset StandardCharsets]
           [java.security MessageDigest])))


(defn ^:async text->sha-256-digest
  "Return SHA-256 (i.e. SHA2-256) digest byte array for the given text."
  ^bytes [^String text]
  #?(:cljs (let [encoder (js/TextEncoder.)
                 data (.encode encoder text)]
             (-> js/crypto.subtle
                 (.digest "SHA-256" data)
                 u/do-await
                 (js/Uint8Array.) ; ArrayBuffer to byte array
                 js->clj))
     :clj (let [cv-bytes (->> (.toString StandardCharsets/UTF_8)
                              (.getBytes text))
                ^MessageDigest
                message-digest (MessageDigest/getInstance "SHA-256")]
            (.update message-digest cv-bytes)
            (.digest message-digest))))
