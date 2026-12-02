(ns kit.generator.modules.dependencies
  "Module dependency order resolution."
  (:require
   [clojure.string :as str]
   [kit.generator.modules :as modules]
   [com.stuartsierra.dependency :as dep]))

;; A :requires entry is either a module key or [module-key opts], where opts
;; holds module-specific options (:feature-flag) for the required module, e.g.
;;   :requires [:kit/html [:kit/sql {:feature-flag :postgres}]]

(defn require-key
  "The module key of a :requires entry."
  [entry]
  (if (vector? entry) (first entry) entry))

(defn- require-opts
  "The options of a :requires entry, or nil when it is a bare module key."
  [entry]
  (when (vector? entry) (second entry)))

(defn- declared-options
  "Walks the :requires closure of module-key, as resolved in ctx, and returns
   {required-key [{:opts opts :required-by module-key} ...]} for every entry
   written as [required-key opts], in walk order."
  [ctx module-key]
  (loop [queue    [module-key]
         seen     #{}
         declared {}]
    (if-let [mk (first queue)]
      (if (or (seen mk) (not (modules/module-exists? ctx mk)))
        (recur (subvec queue 1) seen declared)
        (let [requires (get-in (modules/lookup-module ctx mk) [:module/resolved-config :requires])]
          (recur (into (subvec queue 1) (map require-key requires))
                 (conj seen mk)
                 (reduce (fn [declared entry]
                           (if-let [opts (require-opts entry)]
                             (update declared (require-key entry) (fnil conj [])
                                     {:opts opts :required-by mk})
                             declared))
                         declared
                         requires))))
      declared)))

(defn- check-conflicts
  "Throws when modules ask for different options for the same required module."
  [declared]
  (doseq [[required-key declarations] declared
          :let [distinct-opts (distinct (map :opts declarations))]
          :when (> (count distinct-opts) 1)]
    (throw (ex-info (str "Conflicting requirements for module " required-key ": "
                         (->> declarations
                              (map (fn [{:keys [opts required-by]}] (str required-by " requires " (pr-str opts))))
                              (distinct)
                              (str/join ", ")))
                    {:error        ::conflicting-requires
                     :module-key   required-key
                     :declarations declarations}))))

(defn resolve-required-options
  "Resolves the modules in a loaded ctx for installing module-key, honouring
   the options that :requires entries declare for the modules they require.
   Options the caller passed for a module (in flat `opts`) take precedence over
   declared ones. A declared feature can add :requires of its own, so this
   re-resolves until the options settle.

   Returns {:ctx resolved-ctx :opts effective-opts :declared declarations}.
   > NOTE: opts must be flat options. See kit.api/flat-module-options for more details."
  [loaded-ctx module-key opts]
  (let [max-rounds (inc (count (modules/modules loaded-ctx)))]
    (loop [effective opts
           round     1]
      (let [ctx      (modules/resolve-modules loaded-ctx effective)
            declared (declared-options ctx module-key)
            ;; the first declaration in walk order is used while settling;
            ;; conflicts are reported once the options are stable
            next     (merge (update-vals declared (comp :opts first)) opts)]
        (cond
          (= next effective)
          (do (check-conflicts declared)
              {:ctx ctx :opts effective :declared declared})

          (< round max-rounds)
          (recur next (inc round))

          :else
          (throw (ex-info (str "Could not settle the options :requires declares for " module-key)
                          {:error      ::unsettled-requires
                           :module-key module-key
                           :opts       next})))))))

(defn- build-dependency-tree
  [ancestors ctx module-key opts]
  (when (contains? ancestors module-key)
    (throw (ex-info (str "Cyclic dependency detected for module " module-key) {:ancestors  ancestors
                                                                               :module-key module-key})))
  (if (modules/module-exists? ctx module-key)
    (let [{:module/keys [resolved-config]} (modules/lookup-module ctx module-key)
          {:keys [requires]}               resolved-config]
      {:key module-key
       :dependencies (map #(build-dependency-tree (conj ancestors module-key) ctx (require-key %) opts) requires)})
    (throw (ex-info (str "Module " module-key " not found.")
                    {:module-key module-key}))))

(defn- dependency-tree
  "A tree of module keys and their dependencies.
   > NOTE: opts must be flat options. See kit.api/flat-module-options for more details."
  [ctx module-key opts]
  (build-dependency-tree #{} ctx module-key opts))

(defn- dependency-order
  "List of module keys in topological order based on dependency tree."
  [dep-tree]
  (->> dep-tree
       (tree-seq #(seq (:dependencies %)) :dependencies)
       (reduce (fn [graph node]
                 (-> (reduce (fn [g dep]
                               (dep/depend g (:key node) (:key dep)))
                             graph
                             (:dependencies node))
                     ;; add an artificial root node to handle a single node graph
                     ;; (only one module, no dependencies).
                     (dep/depend ::root (:key node))))
               (dep/graph))
       (dep/topo-sort)
       (remove #(= % ::root))))  ;; remove the artificial root node

(defn dependency-list
  "Flat list of modules, comprising the main module, identified by `module-key`,
   and all its dependencies, topologically sorted based on `:requires`, with
   duplicates removed. The order is guaranteed to be correct for installing modules
   and their dependencies."
  [ctx module-key opts]
    ;; TODO: This can be optimized to avoid building the full tree first.
    ;; This will also avoid having to pass ancestors around.
  (->> (dependency-tree ctx module-key opts)
       (dependency-order)
       (map #(modules/lookup-module ctx %))))

(defn immediate-dependents
  "Returns the set of installed module keys that directly require target-key.
   Used to check whether a module can be safely removed."
  [ctx installed-module-keys target-key]
  (->> installed-module-keys
       (filter (fn [mk]
                 (when (not= mk target-key)
                   (try
                     (let [module (modules/lookup-module ctx mk)
                           requires (get-in module [:module/resolved-config :requires])]
                       (some #{target-key} (map require-key requires)))
                     (catch Exception _ false)))))
       set))
