;   Copyright (c) Shantanu Kumar. All rights reserved.
;   The use and distribution terms for this software are covered by the
;   Eclipse Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;   which can be found in the file LICENSE at the root of this distribution.
;   By using this software in any fashion, you are agreeing to be bound by
;   the terms of this license.
;   You must not remove this notice, or any other, from this software.


(ns plumcp.core.util
  "Common (CLJ, CLJS) utility functions and macros"
  (:require
   #?(:cljs [goog.string :as gstring])
   #?(:cljs [goog.string.format])
   #?(:cljs [plumcp.core.util-node :as un])
   #?(:cljs [plumcp.core.util-cljs :as us]
      :clj [plumcp.core.util-java :as uj])
   #?(:clj [plumcp.core.util.json :as json])
   [clojure.core.protocols :as cp]
   [clojure.pprint :as pp]
   [clojure.string :as str]
   [clojure.walk :as walk])
  #?(:cljs (:require-macros [plumcp.core.util :refer [catch!]])
     :clj (:import
           [clojure.lang ExceptionInfo]
           [java.io PrintWriter]
           [java.net URLDecoder URLEncoder]
           [java.nio.charset StandardCharsets]
           [java.text SimpleDateFormat]
           [java.util Base64 Base64$Encoder Date HexFormat TimeZone])))


;; --- Async handling (CLJC with JS-interop) ---


(defmacro do-async
  "Evaluate body of code as if in an async no-arg function. Useful for
   invocation inside protocol-fn and multi-method, which do not support
   `^:async` metadata tag yet as of CLJS 1.12.145."
  [& body]
  `(let [f# (^:async fn []
              ~@body)]
     (f#)))


(defmacro do-await
  "Await completion of async execution of an expression. Has no effect
   in CLJ, but in CLJS it uses JS-await."
  [expr]
  (if (:ns &env) ;; :ns only exists in CLJS
    `(await ~expr)
    expr))


(defn ^:async await-all
  "Await completion of async execution on a collection of promises. Has
   no effect in CLJ, but in CLJS it uses JS-Promise.all"
  [promise-coll]
  #?(:cljs (-> (vec promise-coll)
               clj->js
               js/Promise.all
               await
               js->clj
               vec)
     :clj promise-coll))


;; --- Backfill ---


#?(:cljs
   (defn format [fstr & args]
     (apply gstring/format fstr args)))


#?(:cljs
   (defn bytes?
     "Return true if x is a byte array."
     [x]
     (instance? js/Uint8Array x)))


#?(:cljs
   (defn byte-array
     "Create a byte array."
     ([size-or-seq]
      (if (integer? size-or-seq)
        (js/Uint8Array. size-or-seq)
        (js/Uint8Array. (clj->js size-or-seq))))
     ([size init-val-or-seq]
      (let [arr (js/Uint8Array. size)]
        (if (integer? init-val-or-seq)
          (doseq [i (range 0 size)]
            (aset arr i init-val-or-seq))
          (doseq [[i x] (->> (seq init-val-or-seq)
                             (take size)
                             (map-indexed vector))]
            (aset arr i x)))))))


#?(:cljs
   (defn slurp
     "Read from given file-name (Node.js only) or URL string. Returns a
      js/Promise."
     [src]
     (when (string? src)
       (let [read-file (fn [file-name]
                         (if us/env-node-js?
                           (js/Promise.resolve (un/slurp-file file-name))
                           (throw (ex-info "Reading file is unsupported"
                                           {:file-name file-name}))))
             fetch-url (fn [url]
                         (-> (js/fetch url)
                             (.then (fn [response]
                                      (.text response)))))]
         ;; test URL
         (cond
           ;; file?
           (str/starts-with? src "file://")
           (read-file (subs src 6))
           ;; URL?
           (str/includes? src "://")
           (fetch-url src)
           ;; filename
           :else
           (read-file src))))))


;; --- Coercion/transformation ---


(defn sequence?
  "Return true if argument is a sequence, flase otherwise."
  [x]
  (or (vector? x)
      (list? x)
      (set? x)))


(defn as-vec
  "Coerce sequence argument into a vector, wrap into vector otherwise."
  [x]
  (if (sequence? x)
    (vec x)
    [x]))


(defn as-str
  "Turn given argument (by reading name if named entity) into a string."
  [x]
  (if (keyword? x)
    (if-let [the-ns (namespace x)]
      (str the-ns "/" (name x))
      (name x))
    (str x)))


(defn repeat-str
  "Repeat given string N times, returning a single string."
  [^long n token]
  (if (pos? n)
    (-> (repeat n token)
        str/join)
    ""))


(defn hex-str
  "Return Hexadecimal string representation of the given number. The
   hex string is not padded unless `len` is specified."
  ([num]
   #?(:cljs (.toString num 16)
      :clj (format "%x" num)))
  ([num len]
   #?(:cljs (let [hs (.toString num 16)]
              (str (repeat-str (- len (count hs)) "0")
                   hs))
      :clj (-> (str "%0" len "x")
               (format num)))))


(defn bytes->hex-lower-case
  "Turn a byte array into a lower-case hex string."
  ^String [^bytes payload]
  #?(:cljs (-> payload
               (amap idx _ (-> (aget ^ints payload idx)
                               (.toString 16)
                               (.padStart 2 "0")))
               str/join)
     :clj (-> (HexFormat/of)
              (.formatHex payload))))


;; --- String pruning ---


(defn stripl
  "Remove specified token from the left side of string."
  [s token]
  (if (str/starts-with? s token)
    (subs s (count token))
    s))


(defn stripr
  "Remove specified token from the right side of string."
  [s token]
  (if (str/ends-with? s token)
    (subs s 0 (- (count s)
                 (count token)))
    s))


;; --- Common predicates ---


(defn non-empty-string?
  "Return true if argument is a non-empty string, false otherwise."
  [s]
  (and (string? s)
       (seq s)))


(defn non-empty-map?
  "Return true if argument is a non-empty map, false otherwise."
  [m]
  (and (map? m)
       (seq m)))


(defn non-empty-vector?
  "Return true if argument is a non-empty vector, false otherwise."
  [v]
  (and (vector? v)
       (seq v)))


(defn non-empty-set?
  "Return true if argument is a non-empty set, false otherwise."
  [v]
  (and (set? v)
       (seq v)))


(defn derefable?
  "Return true if (deref x) is allowed on the argument, false otherwise."
  [x]
  #?(:cljs (satisfies? IDeref x)
     :clj (instance? clojure.lang.IDeref x)))


;; --- Map manipulation ---


(defmacro keyword-map
  "Given symbols bound to values, make a map of symbol keywords and
   corresponding symbol values."
  ([]
   {})
  ([& valsyms]
   (doseq [each valsyms]
     (assert (symbol? each) "Every value must be a symbol"))
   (let [pairs (reduce (fn [acc each]
                         (conj acc (keyword each) each))
                       []
                       valsyms)]
     `{~@pairs #_"reader needs even number of forms in a map" ~@[]})))


(defn assoc-missing
  "Like clojure.core/assoc, except it assoc's only when the key does not
   exist."
  ([m k v]
   (if (contains? m k)
     m
     (assoc m k v)))
  ([m k v & more]
   (->> (partition 2 more)
        (reduce (fn [m [k v]]
                  (assoc-missing m k v))
                (assoc-missing m k v)))))


(defn assoc-some
  "Like clojure.core/assoc, except it assoc's only when value is not nil."
  ([m k v]
   (if (some? v)
     (assoc m k v)
     m))
  ([m k v & more]
   (->> (partition 2 more)
        (reduce (fn [m [k v]]
                  (assoc-some m k v))
                (assoc-some m k v)))))


(defn assoc-some-in
  "Like clojure.core/assoc-in, except it assoc's only when value is not
   nil."
  ([m ks v]
   (if (some? v)
     (assoc-in m ks v)
     m))
  ([m ks v & more]
   (->> (partition 2 more)
        (reduce (fn [m [k v]]
                  (assoc-some-in m k v))
                (assoc-some-in m ks v)))))


(defn copy-keys
  "Copy specified keys from source (map) to destination (map)."
  [map-dest map-src keyseq]
  (->> keyseq
       (reduce (fn [m k]
                 (if (contains? map-src k)
                   (assoc m k (get map-src k))
                   m))
               map-dest)))


(defn filter-vals
  "Return a map of K/V entries in `map` for which (pred val) returns
   logical true."
  [pred map]
  (reduce-kv (fn [m k v]
               (if (pred v)
                 m
                 (dissoc m k)))
             map
             map))


(defn remove-vals
  "Return a map of K/V entries in `map` for which (pred val) returns
   logical false."
  [pred map]
  (reduce-kv (fn [m k v]
               (if (pred v)
                 (dissoc m k)
                 m))
             map
             map))


(defn dict-assoc
  "Assoc K/values in a dictionary (bi-directional map) where both K and
   each value are keys of the same map."
  [m k values]
  (-> (assoc m k values)
      (merge (zipmap values (repeat k)))))


(defn dict-dissoc
  "Dissoc K from a dictionary (bi-directional map) where both K and
   (each of) the corresponding values are keys of the same map."
  [m k]
  (if (contains? m k)
    (let [v (get m k)]
      (-> (if (coll? v)
            (-> dict-dissoc
                (reduce m v))
            (dissoc m v))
          (dissoc k)))
    m))


(defn keywordize-keys-recursively
  "Like clojure.walk/keywordize-keys, but does so recursively."
  [data]
  (-> (fn [element]
        (if (map? element)
          (walk/keywordize-keys element)
          element))
      (walk/postwalk data)))


(defn stringify-keys-recursively
  "Like clojure.walk/stringify-keys, but does so recursively."
  [data]
  (-> (fn [element]
        (if (map? element)
          (walk/stringify-keys element)
          element))
      (walk/postwalk data)))


;; --- Exception convenience ---


(defmacro catch!
  "Evaluate given body of code, returning `[result nil]` on success,
   or `[nil caught]` in case any exception is caught."
  [& body]
  (if (:ns &env) ;; :ns only exists in CLJS
    `(try
       [(do ~@body) nil]
       (catch :default ex#  ; catch everything, not just js/Error
         [nil ex#]))
    `(try
       [(do ~@body) nil]
       (catch Exception ex# ; Throwable is NOT meant to be handled
         [nil ex#]))))


(defn throw!
  "Throw exception using clojure.core/ex-info."
  ([message]
   (throw (ex-info message {})))
  ([message data]
   (throw (ex-info message data)))
  ([message data cause]
   (throw (ex-info message data cause))))


(defn ex-info-parts
  "Return `[ex-message ex-data]` if argument is an `ex-info` exception,
   `nil` otherwise."
  [ex]
  (when (instance? ExceptionInfo ex)
    [(ex-message ex)
     (ex-data ex)
     (ex-cause ex)]))


;; --- Expectation assertion ---


(defn expected!
  "Throw an 'Expected <message>' exception with {:found <found>} data."
  ([found message]
   (throw! (str "Expected " message) {:found found}))
  ([found pred message]
   (if (pred found)
     found
     (expected! found message))))


(defn expected-enum!
  "Throw an 'Expected value to be either of <...>' exception with
   {:found <found>} data. The `enum-set-or-map` argument must be a
   set or a map."
  [found enum-set-or-map]
  (expected! enum-set-or-map #(and (or (set? %) (map? %))
                                   (not-empty %))
             "a non-empty set or a map")
  (expected! found
             #(contains? enum-set-or-map %)
             (str "value to be either of " (if (map? enum-set-or-map)
                                             (keys enum-set-or-map)
                                             enum-set-or-map))))


(defn expected-keys!
  "Throw an 'Expected keys to be present <...>' exception with
   {:found <found>} data. The `set-or-map` argument must be a
   set or a map."
  [set-or-map expected-ks]
  (when-let [missing-ks (->> expected-ks
                             (remove #(contains? set-or-map %))
                             seq)]
    (->> (map pr-str missing-ks)
         (str/join ", ")
         (str "keys to be present ")
         (expected! set-or-map))))


;; --- Time tracking ---


(defn now-millis
  "Return the current time since Epoch (or specified TS) in milliseconds."
  (^long []
   #?(:clj (System/currentTimeMillis)
      :cljs (.getTime (js/Date.))))
  (^long [^long since-millis]
   (- (now-millis) since-millis)))


(defn now-iso8601-utc
  "Return the current time in UTC timezone as ISO 8601 string."
  []
  #?(:clj (let [tz (TimeZone/getTimeZone "UTC")
                df (SimpleDateFormat. "yyyy-MM-dd'T'HH:mm'Z'")]
            (.setTimeZone df tz)
            (.format df (Date.)))
     :cljs (-> (js/Date.)
               (.toISOString))))


;; --- Function invocation ---


(def nop "Do nothing at all, returning nil."
  (constantly nil))


(defn invoke
  "Invoke given function. May be useful with `->` threading macro usage."
  ([f]
   (f))
  ([f arg]
   (f arg))
  ([f arg & more]
   (apply f arg more)))


(defn only-if
  "Return `x` only when `(pred x)` returns truthy, `y` otherwise."
  [pred x y]
  (if (pred x)
    x
    y))


(defn only-when
  "Return `x` only when `(pred x)` returns truthy, `nil` otherwise."
  [pred x]
  (only-if pred x nil))


(defn tee
  "Return a function that acts like `clojure.core/identity`, except that
   it also calls specified fn `(f <value>)` before returning the value."
  [f]
  (fn tee-wrapped [x]
    (f x)
    x))


(defn fcached
  "Memoize `f` for given `millis` duration."
  [f ^long millis]
  (expected! millis int? "millis to be an integer (0 or higher)")
  (if (pos-int? millis)
    (let [mem (atom {})
          xec (fn [args]
                (let [v (apply f args)]
                  (swap! mem assoc args [v (now-millis)])
                  v))]
      (fn [& args]
        (let [m (deref mem)]
          (if (contains? m args)
            (let [[v ts] (get m args)]
              (if (< (now-millis ts) millis)
                v
                (xec args)))
            (xec args)))))
    f))


;; --- Evaluate body of code ---


(defmacro background
  "Evaluate given body of code in the background, without interrupting
   current flow. Options:
   :delay-millis - (long) delay in milliseconds before evaluating body"
  [& opts+body]
  (let [[options body] (if (and (> (count opts+body) 1)
                                (map? (first opts+body)))
                         [(first opts+body) (rest opts+body)]
                         [{} opts+body])]
    (if (:ns &env) ;; :ns only exists in CLJS
      `(let [delay-millis# (:delay-millis ~options 0)]
         (js/setTimeout (fn []
                          ~@body)
                        delay-millis#))
      `(let [delay-millis# (:delay-millis ~options 0)]
         (uj/background-exec
          (Thread/sleep (long delay-millis#))
          ~@body)))))


(defn dotee
  "An alternative to `clojure.core/doto` that behaves like the `tee`
   Unix command by invoking `(f x & args)` before returning `x`."
  ([x f]
   (f x)
   x)
  ([x f & args]
   (apply f x args)
   x))


;; --- Chain of execution ---


(defn induce
  "Equivalent of `clojure.core/reduce` over a collection of (fn [v])
   with `init` initial value."
  [init f-coll]
  (reduce (fn [v f]
            (f v))
          init
          f-coll))


(defmacro induce->
  "Same as `clojure.core/->` but implemented using reduce, so that any
   step can return `(reduced <val>)` to short circuit execution."
  [init & steps]
  (let [f-coll (mapv (fn [form]
                       (let [vsym (gensym "value")]
                         `(fn [~vsym]
                            ~(if (list? form)
                               `(~(first form) ~vsym ~@(rest form))
                               `(~form ~vsym)))))
                     steps)]
    `(induce ~init [~@f-coll])))


(defmacro induce->>
  "Same as `clojure.core/->>` but implemented using reduce, so that any
   step can return `(reduced <val>)` to short circuit execution."
  [init & steps]
  (let [f-coll (mapv (fn [form]
                       (let [vsym (gensym "value")]
                         `(fn [~vsym]
                            ~(if (list? form)
                               `(~@form ~vsym)
                               `(~form ~vsym)))))
                     steps)]
    `(induce ~init [~@f-coll])))


;; --- Printing ---


(defn pprint-str
  "Return pretty-printed data as a string."
  [data]
  (if (string? data)
    data
    (with-out-str (pp/pprint data))))


(defn err
  "Print to (STD)ERR using the printer fn and args."
  [printer-f & args]
  (let [s (with-out-str (apply printer-f args))]
    #?(:cljs (if us/env-node-js?
               (do (.write js/process.stderr s) ; print no extra newline
                   ; Returns: false if the stream wishes for the calling
                   ; code to wait for the 'drain' event to be emitted before
                   ; continuing to write additional data; otherwise true
                   nil)
               (js/console.error s))
       :clj (binding [*out* *err*]
              (print s)
              (flush)))))


(defn eprn
  "Like `prn`, but to STDERR."
  [& args]
  (apply err prn args))


(defn eprint
  "Like `print`, but to STDERR."
  [& args]
  (apply err print args))


(defn eprintln
  "Like `println`, but to STDERR."
  [& args]
  (apply err println args))


(defn epprint
  "Like clojure.pprint/pprint, but to STDERR."
  [arg]
  (err pp/pprint arg))


(defn humanize
  "Make given value (maybe large graph of data) human-readable for the
   ultimate purpose of human-inspection. Original data is transformed."
  [x]
  (let [primitive? (fn [y] (or (nil? y)
                               (string? y)
                               (number? y)
                               (boolean? y)
                               (char? y)
                               (keyword? y)
                               (symbol? y)))
        array? (fn [x]
                 #?(:cljs (js/Array.isArray x)
                    :clj (.isArray (.getClass x))))
        x (try
            (cp/datafy x)
            (catch #?(:clj Exception :cljs :default) _
              x))]
    (cond
      (primitive? x) x
      (array? x)     (as-> #?(:cljs ""
                              :clj (str ":"
                                        (.getComponentType (.getClass x)))) $
                       (format "<array%s[%d]>" $ (alength x))
                       (symbol $))
      (map? x)       (reduce-kv
                      (fn [m k v]
                        (assoc m (humanize k)
                               (humanize v)))
                      (empty x)
                      x)
      (vector? x)    (mapv humanize x)
      (set? x)       (into (empty x) (map humanize x))
      (list? x)      (apply list (map humanize x))
      (seq? x)       '<lazy-seq>
      (volatile? x)  '<volatile>
      (derefable? x) '<to-deref>
      (var? x)       (str x)
      (fn? x)        '<fn>
      :else          '<+>)))


(defn dprint
  "Pretty-print for debugging."
  [header data]
  (let [h-text (str header)
        h-tlen (count h-text)
        h-cols (-> (str/index-of h-text \newline)
                   (or h-tlen)
                   (min h-tlen))
        h-line (repeat-str h-cols "-")
        e-line (repeat-str h-cols "~")]
    (eprintln h-line)
    (eprintln header)
    (eprintln h-line)
    (epprint (humanize data))
    (eprintln e-line)
    (eprintln))
  data)


(defn print-stack-trace
  "Print stack trace to the STDERR or error console."
  [e]
  (eprintln e)
  (when (instance? #?(:cljs js/Error :clj Throwable) e)
    #?(:cljs (js/console.error e.stack)  ;(.trace js/console)
       :clj (.printStackTrace ^Throwable e ^PrintWriter *err*))))


(defn wraptee
  "Wrap a function with in/out/err fns, most commonly to debug-print."
  ([f in out err]
   (fn [& args]
     (apply in args)
     (let [[rv ex] (catch! (apply f args))]
       (if ex
         (do (err ex) (throw ex))
         (do (out rv) rv)))))
  ([f]
   (wraptee f
            (fn [& args]
              (eprintln (format "[->>Entered %s]\n" f))
              (apply eprn args) (eprintln))
            (fn [rv]
              (eprintln (format "[Exiting %s->>]\n" f))
              (eprn rv) (eprintln))
            (fn [ex]
              (eprintln (format "[! THROWN %s !]\n" f))
              (eprn ex) (eprintln)))))


;; --- UUID generation ---


(defn uuid-v4
  "Return a random UUID-v4 string."
  []
  (str (random-uuid)))


(defn uuid-v7
  "Generate a random UUID-v7 (time ordered) string.
   Ref: https://gist.github.com/fabiolimace/c725349dd34aedc7b69867dabec59c08
   See: https://gist.github.com/fabiolimace/c0c11c5ea013d4ec54cf6b0d43d366c6"
  []
  (let [random (fn [^long bits]
                 (let [bits (min 52 bits)]
                   #?(:cljs (-> (js/Math.random)
                                (* (js/Math.pow 2 bits))
                                js/Math.floor)
                      :clj (-> (Math/random)
                               (* (Math/pow 2 bits))
                               Math/floor  ; returns double
                               long))))
        millis (now-millis)
        time0x (hex-str millis 12)
        rawstr (str (subs time0x 0 8)
                    \-
                    (subs time0x 8 12)
                    \-
                    (hex-str (random 16) 4)
                    \-
                    (hex-str (random 16) 4)
                    \-
                    (hex-str (random 48) 12))]
    (str (subs rawstr 0 14)
         \7  ; version
         (subs rawstr 15 19)
         (rand-nth [\8 \9 \a \b])  ; variant
         (subs rawstr 20))))


;; --- Base64 conversion ---


(defn str->byte-array
  [^String s]
  (when (string? s)
    #?(:cljs (let [encoder (js/TextEncoder.)]
               (.encode encoder s))
       :clj (.getBytes s))))


(defn bytes->base64-url-encode
  "URL-encode given byte array as a Base64 string."
  ^String [^bytes payload]
  #?(:cljs (-> (->> (js/Uint8Array. payload)
                    (map #(js/String.fromCharCode %))
                    (str/join ""))
               (js/btoa)
               (str/replace "+" "-")
               (str/replace "/" "_")
               (str/replace #"=+$" ""))
     :clj (-> ^Base64$Encoder (Base64/getUrlEncoder)
              (.withoutPadding)
              (.encodeToString payload))))


(defn bytes->base64-string ^String [^bytes raw-bytes]
  #?(:cljs (let [decoder (js/TextDecoder. "utf8")]
             (-> (.decode decoder raw-bytes)
                 js/btoa))
     :clj (-> (Base64/getEncoder)
              (.encodeToString raw-bytes))))


(defn base64-string->bytes ^bytes [^String base64-string]
  #?(:cljs (-> (js/atob base64-string)
               (.split "")
               (.map (fn [c] (.charCodeAt c 0)))
               (js/Uint8Array.))
     :clj (-> (Base64/getDecoder)
              (.decode base64-string))))


(defn as-base64-str [x x-name]
  (cond
    (string? x) x  ; assume Base64 string
    (bytes? x) (bytes->base64-string x)
    :else (expected! x (str x-name
                            " to be a Base64 string or byte-array"))))


;; --- URL codec ---


(defn url-encode
  "Encode given token in URL-safe manner. Map/Collection tokens are
   treated as follows:
   Map: Token is treated as URL name/value parameters, delimited with '&'
   Coll: Token is considered URL name=value parameters, delimited with '&'"
  [token]
  (cond
    (map? token) (->> (seq token)
                      (map (fn [[k v]]
                             (str (url-encode k)
                                  "="
                                  (url-encode v))))
                      (str/join "&"))
    (coll? token) (->> (seq token)
                       (map (fn [item]
                              (let [[n v] (str/split item #"=" 2)]
                                (str (url-encode (str n))
                                     "="
                                     (url-encode (str v))))))
                       (str/join "&"))
    :else (let [stoken (str token)]
            #?(:cljs (js/encodeURIComponent stoken)
               :clj (->> (.toString StandardCharsets/UTF_8)
                         (URLEncoder/encode stoken))))))


(defn url-decode
  "URL-decode a string token, assuming the token is part of a URL."
  [^String stoken]
  #?(:cljs (js/decodeURIComponent stoken)
     :clj (->> (.toString StandardCharsets/UTF_8)
               (URLDecoder/decode stoken))))


(defn url-query-string
  "Extract the query string from given URL, and decode it."
  [url-string]
  (-> url-string
      (str/split #"\?" 2)
      second
      (or "")
      url-decode))


(defn url-query-params
  [decoded-query-string]
  (->> (str/split decoded-query-string #"\&")
       (map #(str/split % #"="))
       (reduce (fn [m [k v]]
                 (assoc m k v))
               {})))


(defn split-web-url
  "Split given (http/https) URL returning [base uri] for a valid URL,
   nil otherwise."
  [web-url]
  (when-let [[_ base
              uri] (-> #"(http[s]?\://[\w0-9\-\.]+(?:\:\d+)?)(.*)"
                       (re-matches web-url))]
    [base (if (empty? uri)
            "/"
            uri)]))


(defn inject-uri-prefix
  "Given a web URL, prefix the URI with specified token (if absent) and
   return the re-constructed URL."
  [orig-url uri-prefix]
  (when-let [[base uri] (split-web-url orig-url)]
    (if (str/starts-with? uri uri-prefix)
      orig-url
      (str base uri-prefix (when (not= "/" uri)
                             uri)))))


;; --- JSON codec ---


(defn json-parse
  "Parse JSON string as data. Map keys are converted into keywords.
   See: json-parse-str"
  [json-str]
  #?(:cljs (-> (.parse js/JSON json-str)
               (js->clj :keywordize-keys true))
     :clj  (json/json-parse json-str)))


(defn json-parse-str
  "Parse JSON string as data.
   See: json-parse"
  [json-str]
  #?(:cljs (-> (.parse js/JSON json-str)
               (js->clj))
     :clj  (json/json-parse-str json-str)))


(defn json-write
  "Emit JSON string from given data."
  [data]
  #?(:cljs (.stringify js/JSON
                       (clj->js data))
     :clj  (json/json-write data)))


;; --- URI-template handling ---


(defn uri-template->variable-names
  "Given a string URI-template with {param} e.g. `/foo/{id}/bar/{subId}`
   return a vector of arg names, e.g. `[\"id\" \"subId\"]`."
  [uri-template]
  (->> uri-template
       (re-seq #"\{([a-zA-Z0-9_]+)\}")
       (mapv second)))


(defn uri-template->matching-regex
  "Given a string URI-template with {param} e.g. /foo/{id}/bar/{subId}
   return `(fn [uri]) -> match-result`."
  [uri-template]
  (-> uri-template
      (str/replace #"\{([a-zA-Z0-9_]+)\}" "([a-zA-Z0-9_]+)")
      re-pattern))


;; --- SSE utility fns ---


(defn chunkify-string-lines
  "Given a sequence of string lines, return a sequence of chunks of
   non-empty string lines. Every chunk is a collection of non-empty
   string lines."
  [string-lines]
  (let [splitter (comp boolean seq)]
    (->> string-lines
         (partition-by splitter)
         (filter #(-> % first seq)))))


(defn parse-sse-event-lines
  "Match the given lines-of-string against the following pattern:
   ```
   event: message
   id: <id> (optional)
   data: <string>
   ```
   Return the data-string if found, nil otherwise."
  [event-lines]
  (when (some #{"event: message"
                "event:message"} event-lines)
    (when-some [data-line (some #(when (str/starts-with? % "data:") %)
                                event-lines)]
      (-> (subs data-line 5)
          str/trim))))


(defn make-sse-event-string
  "Generate SSE event string from given `event-id` and `data-string`."
  [event-id data]
  (str "event: message\nid: " event-id
       "\ndata: " (json-write data) "\n\n"))


;; --- Var discovery ---


;; Adapted from:
;; https://ask.clojure.org/index.php/10965/how-do-you-access-namespace-values-in-a-macro?show=10979#a10979
#?(:clj
   (defmacro find-vars
     "Find vars from given (or current) namespace or namespace symbol.
      Caution: Being a macro, it finds vars at the call-site - take
               care when calling this macro within a function."
     ([ns-or-sym]
      (let [syms (if (:ns &env) ;; :ns only exists in CLJS
                   ;; cljs.env require at ns-level needs CLJS dependency
                   ;; undesirable for CLJ apps, so use requiring-resolve
                   (let [ns-sym (if (symbol? ns-or-sym)
                                  ns-or-sym
                                  (ns-name ns-or-sym))]
                     (-> (requiring-resolve 'cljs.env/*compiler*)
                         deref deref  ; deref var, then deref atom
                         (get-in [:cljs.analyzer/namespaces
                                  ns-sym
                                  :defs])
                         keys
                         (->> (mapv #(symbol (str ns-sym "/" %))))))
                   (mapv symbol (-> (if (symbol? ns-or-sym)
                                      (the-ns ns-or-sym)
                                      ns-or-sym)
                                    ns-publics
                                    vals)))
            form (->> syms
                      (mapv #(list 'var %)))]
        `[~@form]))
     ([]
      `(find-vars ~*ns*))))
